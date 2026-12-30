/*******************************************************************************************************
 *
 * ModelScene.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.scene;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;

import org.locationtech.jts.geom.Geometry;

import com.jogamp.opengl.fixedfunc.GLMatrixFunc;

import gama.api.runtime.GeneralSynchronizer;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.IField;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.ILayer;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.util.file.GamaGeometryFile;
import gama.dev.DEBUG;
import gama.ui.display.opengl.IOpenGL;
import gama.ui.display.opengl.renderer.IOpenGLRenderer;
import gama.ui.display.opengl.scene.layers.AxesLayerObject;
import gama.ui.display.opengl.scene.layers.FrameLayerObject;
import gama.ui.display.opengl.scene.layers.LayerObject;
import gama.ui.display.opengl.scene.layers.LayerObjectWithTrace;
import gama.ui.display.opengl.scene.layers.OverlayLayerObject;
import gama.ui.display.opengl.scene.geometry.PrimitiveObject;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;

/**
 *
 * The class ModelScene. A repository for all the objects that constitute the scene of a model : strings, images,
 * shapes... 04/03/14: Now organized by layers to address the issue of z depth
 *
 * @author drogoul
 * @since 3 mai 2013
 *
 */
public class ModelScene {

	static {
		DEBUG.OFF();
	}

	/** The Constant AXES_KEY. */
	public static final String AXES_KEY = "__axes__0";

	/** The Constant FRAME_KEY. */
	public static final String FRAME_KEY = "__frame__0";

	/** The layers. */
	protected final IMap<String, LayerObject> layers = GamaMapFactory.create();

	/** The current layer. */
	protected LayerObject currentLayer;

	private final Map<ILayer, LayerObject> recycledLayers = new IdentityHashMap<>();
	private final Map<Object, double[]> fieldBuffers = new IdentityHashMap<>();
	private Map<ILayer, Integer> layerOrder;

	/** The renderer. */
	protected final IOpenGLRenderer renderer;

	/** The rendered. */
	private volatile boolean rendered = false;

	/** The synchronizer to release once this scene has been rendered on the GL thread. */
	private volatile GeneralSynchronizer synchronizer;

	/**
	 * Instantiates a new model scene.
	 *
	 * @param renderer
	 *            the renderer
	 * @param withWorld
	 *            the with world
	 */
	public ModelScene(final IOpenGLRenderer renderer, final boolean withWorld) {
		this.renderer = renderer;
		// maxZ = renderer.getMaxEnvDim() * GamaPreferences.Displays.OPENGL_Z_FACTOR.getValue() / 10d;
		if (withWorld) { initWorld(); }
	}

	public void setSynchronizer(final GeneralSynchronizer synchronizer) {
		if (synchronizer == null) return;
		final GeneralSynchronizer previous = this.synchronizer;
		if (previous != null && previous != synchronizer) { previous.release(); }
		this.synchronizer = synchronizer;
	}

	public void releaseSynchronizer() {
		final GeneralSynchronizer current = this.synchronizer;
		if (current != null) {
			this.synchronizer = null;
			current.release();
		}
	}

	/**
	 * Inits the world.
	 */
	protected void initWorld() {
		if (renderer.getData().isDrawEnv()) {
			layers.put(FRAME_KEY, new FrameLayerObject(renderer));
			layers.put(AXES_KEY, new AxesLayerObject(renderer));
		}
	}

	/**
	 * @param context
	 *            Called every new iteration when updateDisplay() is called on the surface
	 */
	public void wipe(final IOpenGL gl) {
		layers.forEach((name, layer) -> { if (layer != null && !layer.isStatic()) { layer.clear(gl); } });
		// Wipe the textures.
		gl.deleteVolatileTextures();
	}

	/**
	 * Draw.
	 *
	 * @param gl
	 *            the gl
	 */
	public void draw(final IOpenGL gl) {
		// if (index++ == 0) {
		// DEBUG.OUT("Drawing the first scene");
		// } else {
		// DEBUG.OUT("Drawing scene " + index);
		// }
		double maxZ = renderer.getMaxEnvDim() * 0.005;
		long objectNumber = 0, worldLayerNumber = 0;
		// Count each layer's objects once per frame: counting walks the whole trace and is called repeatedly
		// by scene-level code, so the second pass below reuses these counts instead of re-walking the layers.
		final ArrayList<Long> layerCounts = new ArrayList<>(layers.size());
		for (final LayerObject layer : layers.values()) {
			if (layer != null && layer.isVisible()) {
				final long count = layer.numberOfZTranslatedObjects();
				layerCounts.add(count);
				objectNumber += count;
				if (!layer.isOverlay()) { worldLayerNumber++; }
			}
		}
		final double zIncrement = renderer.getData().isMapOrder() || objectNumber < 1
				|| !GamaPreferences.Displays.OPENGL_Z_FIGHTING.getValue() ? 0d
				: maxZ / Math.max(objectNumber, worldLayerNumber) * GamaPreferences.Displays.OPENGL_Z_FACTOR.getValue();

		final double previousIncrement = gl.getCurrentZIncrement();
		final double previousTranslation = gl.getCurrentZTranslation();
		gl.push(GLMatrixFunc.GL_MODELVIEW);
		try {
			gl.setZIncrement(renderer.getData().isOrtho() ? 0D : zIncrement);
			// AD called here so that it is inside the keystone drawing. See #3285
			gl.rotateModel();
			long objectIndex = 0;
			long layerIndex = 0;
			int visibleIndex = 0;
			for (LayerObject layer : layers.values()) {
				if (layer != null && layer.isVisible()) {
					final boolean worldLayer = !layer.isOverlay();
					if (worldLayer) { layerIndex++; }
					gl.setCurrentZTranslation(objectIndex * gl.getCurrentZIncrement());
					objectIndex += layerCounts.get(visibleIndex++);
					gl.push(GLMatrixFunc.GL_MODELVIEW);
					try {
						if (worldLayer) { gl.translateBy(0, 0, layerIndex * zIncrement); }
						if (renderer.getPickingHelper().isBeginningPicking() && !layer.isPickable()) { continue; }
						layer.draw(gl);
					} catch (final RuntimeException r) {
						DEBUG.ERR("Runtime error " + r.getMessage() + " in OpenGL loop");
						r.printStackTrace();
					} finally {
						gl.pop(GLMatrixFunc.GL_MODELVIEW);
					}
				}
			}
			rendered = true;
			releaseSynchronizer();
		} finally {
			gl.setZIncrement(previousIncrement);
			gl.setCurrentZTranslation(previousTranslation);
			gl.pop(GLMatrixFunc.GL_MODELVIEW);
		}
	}

	/**
	 * Adds the string.
	 *
	 * @param string
	 *            the string
	 * @param attributes
	 *            the attributes
	 */
	public void addString(final String string, final IDrawingAttributes attributes) {
		if (currentLayer != null) { currentLayer.addString(string, attributes); }
	}

	/**
	 * Adds the geometry file.
	 *
	 * @param file
	 *            the file
	 * @param attributes
	 *            the attributes
	 */
	public void addGeometryFile(final GamaGeometryFile file, final IDrawingAttributes attributes) {
		if (currentLayer != null) { currentLayer.addFile(file, attributes); }
	}

	public void addGeometryFile(final GamaGeometryFile file, final IDrawingAttributes attributes, final String key) {
		if (currentLayer != null) { currentLayer.addFile(file, attributes, key); }
	}

	/**
	 * Adds the image.
	 *
	 * @param img
	 *            the img
	 * @param attributes
	 *            the attributes
	 */
	public void addImage(final Object img, final IDrawingAttributes attributes) {
		if (currentLayer != null) { currentLayer.addImage(img, attributes); }
	}

	/**
	 * Adds the geometry.
	 *
	 * @param geometry
	 *            the geometry
	 * @param attributes
	 *            the attributes
	 */
	public void addGeometry(final Geometry geometry, final IDrawingAttributes attributes) {
		if (currentLayer != null) { currentLayer.addGeometry(geometry, attributes); }
	}

	public void addGeometry(final gama.api.ui.displays.GeometryDrawing command, final IDrawingAttributes attributes) {
		if (currentLayer != null) { currentLayer.addGeometry(command, attributes); }
	}

	public void addGridLines(final int cols, final int rows, final double width, final double height,
			final IDrawingAttributes attributes) {
		if (currentLayer != null) {
			currentLayer.addGeometryObject(new gama.ui.display.opengl.scene.geometry.GridLineObject(
					cols, rows, width, height, attributes.snapshot()));
		}
	}

	public void addPrimitive(final Geometry geometry, final double scale, final IPoint center,
			final IDrawingAttributes attributes) {
		if (currentLayer != null) {
			currentLayer.addPrimitive(new PrimitiveObject(geometry, scale, center, attributes.snapshot()));
		}
	}

	public void addPrimitive(final java.util.function.Function<IShape.Type, Geometry> geometry,
			final double scale, final IPoint center, final IDrawingAttributes attributes) {
		if (currentLayer != null) {
			currentLayer.addPrimitive(new PrimitiveObject(geometry, scale, center, attributes.snapshot()));
		}
	}

	public void addPrimitive(final java.util.function.Function<IShape.Type, Geometry> geometry, final double scaleX,
			final double scaleY, final double scaleZ, final IPoint center, final IDrawingAttributes attributes) {
		if (currentLayer != null) {
			currentLayer
					.addPrimitive(new PrimitiveObject(geometry, scaleX, scaleY, scaleZ, center, attributes.snapshot()));
		}
	}

	/**
	 * Adds the field.
	 *
	 * @param fieldValues
	 *            the field values
	 * @param attributes
	 *            the attributes
	 */
	public void addField(final IField fieldValues, final IDrawingAttributes attributes) {
		if (currentLayer == null) return;
		boolean owned = false;
		for (final double[] buffer : fieldBuffers.values()) {
			if (buffer == fieldValues.getMatrix()) { owned = true; break; }
		}
		if (owned) {
			currentLayer.addField(fieldValues, attributes);
		} else {
			final var copied = fieldValues.copy(renderer.getSurface().getScope(), null, true);
			if (!(copied instanceof IField snapshot)) {
				throw new IllegalStateException("A displayed field must provide a field-preserving copy");
			}
			currentLayer.addField(snapshot, attributes);
		}
	}

	/**
	 * Dispose.
	 */
	public void dispose() {
		// DEBUG.OUT("ModelScene #" + myIndex + ": Layers keys before disposing = " + layers.keySet());
		releaseSynchronizer();
		layers.clear();
		currentLayer = null;
		recycledLayers.clear();
		fieldBuffers.clear();
		layerOrder = null;
	}

	/**
	 * Begin drawing layers.
	 */
	public void beginDrawingLayers() {}

	/**
	 * End drawing layers.
	 */
	public void endDrawingLayers() {
		// zIncrement = computeVisualZIncrement();
	}

	/** Restore declaration order when an initially hidden layer is first added to a later scene. */
	public void orderLayers() {
		final var definitions = renderer.getSurface().getManager().getItems();
		boolean changed = layerOrder == null || layerOrder.size() != definitions.size();
		if (!changed) {
			for (int i = 0; i < definitions.size(); i++) {
				if (!Integer.valueOf(i).equals(layerOrder.get(definitions.get(i)))) {
					changed = true;
					break;
				}
			}
		}
		if (changed) {
			if (layerOrder == null) {
				layerOrder = new IdentityHashMap<>();
			} else {
				layerOrder.clear();
			}
			for (int i = 0; i < definitions.size(); i++) { layerOrder.put(definitions.get(i), i); }
		}
		int previous = -1;
		boolean ordered = true;
		for (final LayerObject layer : layers.values()) {
			final int order = layer.layer == null ? -1 : layerOrder.getOrDefault(layer.layer, Integer.MAX_VALUE);
			if (order < previous) {
				ordered = false;
				break;
			}
			previous = order;
		}
		if (ordered) return;
		final var entries = new ArrayList<>(layers.entrySet());
		entries.sort((a, b) -> Integer.compare(
				a.getValue().layer == null ? -1 : layerOrder.getOrDefault(a.getValue().layer, Integer.MAX_VALUE),
				b.getValue().layer == null ? -1 : layerOrder.getOrDefault(b.getValue().layer, Integer.MAX_VALUE)));
		layers.clear();
		for (final var entry : entries) { layers.put(entry.getKey(), entry.getValue()); }
	}

	/**
	 * Rendered.
	 *
	 * @return true, if successful
	 */
	public boolean rendered() {
		return rendered;
	}

	/**
	 * Reload.
	 */
	public void reload() {
		dispose();
		initWorld();
	}

	/**
	 * Begin drawing layer.
	 *
	 * @param layer
	 *            the layer
	 * @param alpha
	 *            the alpha
	 */
	public LayerObject beginDrawingLayer(final ILayer layer, final Double alpha) {
		final String key = layer.getName() + layer.getDefinition().getOrder();
		currentLayer = layers.get(key);
		LayerObject replaced = null;
		if (currentLayer != null && !layer.getData().isDynamic()) {
			replaced = currentLayer;
			currentLayer = null;
		}
		if (currentLayer == null) {
			if (layer.getData().isDynamic() && layer.getData().getTrace() == 0 && !layer.isOverlay()) {
				currentLayer = recycledLayers.remove(layer);
				if (currentLayer != null) { currentLayer.resetForReuse(); }
			}
			// DEBUG.OUT("ModelScene #" + myIndex + ": Layer " + layer.getName() + " is not present in the scene");
			if (currentLayer == null) { currentLayer = layer.isOverlay() ? new OverlayLayerObject(renderer, layer)
					: layer.getData().getTrace() > 0 ? new LayerObjectWithTrace(renderer, layer)
					: new LayerObject(renderer, layer); }
			// DEBUG.OUT("ModelScene #" + myIndex + ": Creating layer " + " : static " + currentLayer.isStatic()
			// + "; trace " + currentLayer.hasTrace());
			layers.put(key, currentLayer);
		}
		// DEBUG.OUT("ModelScene #" + myIndex + ": Layers keys after creation = " + layers.keySet());
		currentLayer.captureState();
		currentLayer.setAlpha(alpha);
		return replaced;
	}

	public boolean containsLayerObject(final LayerObject object) {
		for (final LayerObject value : layers.values()) { if (value == object) return true; }
		return false;
	}

	/**
	 * @return
	 */
	public ModelScene copyStatic() {
		// DEBUG.OUT("Creating static scene");
		final ModelScene newScene = new ModelScene(renderer, false);
		// DEBUG.OUT("ModelScene #" + myIndex + ": layers keys before copying to static = " + layers.keySet());
		layers.forEach((name, layer) -> {

			// DEBUG.OUT("ModelScene #" + myIndex + ": Examining layer " + name + " : static " + layer.isStatic()
			// + "; trace " + layer.hasTrace());
			if (layer.isStatic() || layer.hasTrace()) {
				// DEBUG.OUT("===>> Adding " + name + " as static ");
				newScene.layers.put(name, layer);
				layer.markShared();
				if (layer.layer != null) { fieldBuffers.remove(layer.layer.getDefinition()); }
			}
		});

		return newScene;
	}

	public double[] getFieldBuffer(final Object owner, final int length) {
		double[] buffer = fieldBuffers.get(owner);
		if (buffer == null || buffer.length != length) {
			buffer = new double[length];
			fieldBuffers.put(owner, buffer);
		}
		return buffer;
	}

	/** Called on the GL thread only after this retired scene has been wiped. */
	public void recycle() {
		for (final LayerObject layer : layers.values()) {
			if (layer.getClass() == LayerObject.class && !layer.isStatic() && !layer.hasTrace() && !layer.wasShared()) {
				recycledLayers.put(layer.layer, layer);
			}
		}
		layers.clear();
		currentLayer = null;
	}

	public void reuseFrom(final ModelScene scene) {
		rendered = false;
		synchronizer = null;
		if (scene == null) {
			initWorld();
		} else {
			scene.layers.forEach((key, layer) -> {
				if (layer.isStatic() || layer.hasTrace()) { layers.put(key, layer); }
			});
		}
	}

}
