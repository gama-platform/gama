/*******************************************************************************************************
 *
 * GL4CameraController.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.util.Collection;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.jogamp.newt.event.InputEvent;
import com.jogamp.newt.event.KeyEvent;
import com.jogamp.newt.event.KeyListener;
import com.jogamp.newt.event.MouseEvent;
import com.jogamp.newt.event.MouseListener;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.gaml.types.Types;
import gama.api.runtime.SystemInfo;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.layers.ICameraDefinition;
import gama.api.utils.geometry.GamaCoordinateSequenceFactory;
import gama.api.utils.geometry.ICoordinates;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.prefs.GamaPreferences;
import gama.gaml.operators.Maths;
import gama.ui.display.opengl4.producer.GL4Graphics;
import gama.ui.display.opengl4.protocol.CameraSnapshot;
import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.ViewportCommand;
import gama.ui.display.opengl4.renderer.GL4Engine;
import gama.ui.shared.utils.ViewsHelper;
import gama.ui.shared.utils.WorkbenchHelper;
import gama.ui.shared.views.toolbar.IToolbarDecoratedView.ICameraHelper;

/**
 * Pure-protocol interactive camera, ROI, and keystone controller for the standalone OpenGL 4.1 Core backend.
 *
 * <p>
 * Never invokes OpenGL directly: every camera or keystone change emits immutable {@link ViewportCommand}s to
 * {@link GL4Engine}, and ray-ground unprojection reads lock-free from {@link GL4Engine#getCameraSnapshot()}.
 * </p>
 */
public final class GL4CameraController implements ICameraHelper, MouseListener, KeyListener {

	// Matches GamaCoordinateSequenceFactory.getKeystoneIdentity(): 0=BL, 1=TL, 2=TR, 3=BR.
	private static final float[] IDENTITY_KEYSTONE = { 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f };

	private final IDisplayData data;
	private final GL4Engine engine;
	private final GL4Canvas canvas;
	private final Runnable onZoomFit;
	private final BooleanSupplier arrowKeysRedefined;
	private final BooleanSupplier escKeyRedefined;
	private final BiPredicate<Integer, Integer> isOverDisplayControl;
	private final Consumer<IEnvelope> onRoiSelected;
	private final boolean useNumKeys = GamaPreferences.Displays.OPENGL_NUM_KEYS_CAM.getValue();

	// Camera spherical state matching GAMA's Y-negated Z-up world coordinates.
	private double theta = -90.0;
	private double phi = 0.001;
	private boolean flipped;
	private double lastPosX = Double.NaN;
	private double lastPosY = Double.NaN;
	private double lastPosZ = Double.NaN;
	private double lastTargetX = Double.NaN;
	private double lastTargetY = Double.NaN;
	private double lastTargetZ = Double.NaN;
	private final IPoint up = GamaPointFactory.create(0d, 1d, 0d);
	private volatile double resizeScaleFactor = 1.0;

	// Mouse coordinates are tracked in physical framebuffer pixels matching NEWT MouseEvent coordinates.
	private final IPoint mousePosition = GamaPointFactory.create(0d, 0d, 0d);
	private final IPoint lastMousePressedPosition = GamaPointFactory.create(0d, 0d, 0d);
	private final IPoint firstMousePressedPosition = GamaPointFactory.create(0d, 0d, 0d);
	private final IPoint positionInTheWorld = GamaPointFactory.create(0d, 0d, 0d);

	// Scratch arrays for lock-free unprojection inside synchronized interaction methods.
	private final float[] scratchNear = new float[3];
	private final float[] scratchFar = new float[3];

	private volatile boolean firstTimeMouseDown = true;
	private volatile boolean ctrlPressed;
	private volatile boolean shiftPressed;
	private volatile boolean mouseLeftPressed;
	private volatile boolean controlGesture;
	private volatile boolean goesForward;
	private volatile boolean goesBackward;
	private volatile boolean strafeLeft;
	private volatile boolean strafeRight;

	private volatile IEnvelope roiEnvelope;
	private volatile boolean roiCurrentlyDrawn;
	private volatile boolean roiSticky;

	private volatile boolean keystoneMode;
	private volatile int keystoneSelectedCorner = -1;
	private volatile int keystoneHoveredCorner = -1;
	private volatile boolean disposed;

	/**
	 * Creates a camera controller driving {@code engine} from NEWT input received on {@code canvas}.
	 */
	public GL4CameraController(final IDisplayData data, final GL4Engine engine, final GL4Canvas canvas,
			final Runnable onZoomFit, final BooleanSupplier arrowKeysRedefined, final BooleanSupplier escKeyRedefined,
			final BiPredicate<Integer, Integer> isOverDisplayControl, final Consumer<IEnvelope> onRoiSelected) {
		this.data = data;
		this.engine = engine;
		this.canvas = canvas;
		this.onZoomFit = onZoomFit;
		this.arrowKeysRedefined = arrowKeysRedefined;
		this.escKeyRedefined = escKeyRedefined;
		this.isOverDisplayControl = isOverDisplayControl;
		this.onRoiSelected = onRoiSelected;
		initialize();
	}

	/** Attaches NEWT mouse and keyboard listeners to the owning canvas. */
	public void hook() {
		if (canvas != null) {
			canvas.addCameraListeners(this, this);
		}
	}

	/** Detaches NEWT listeners and marks this controller disposed. */
	public void dispose() {
		disposed = true;
		if (canvas != null) {
			canvas.removeCameraListeners(this, this);
		}
	}

	/** Resets the camera to the current definition, updates spherical angles, and publishes {@link CameraState}. */
	public synchronized void initialize() {
		flipped = false;
		data.resetCamera();
		updateSphericalCoordinatesFromLocations();
		recomputeUpVector();
		publishCameraState(false);
	}

	/** Switches to a preset or named camera definition and publishes the updated {@link CameraState}. */
	public synchronized void applyPreset(final String name) {
		final String resolved = normalizePresetName(name);
		if (resolved != null && !resolved.equals(data.getCameraName())) {
			data.setCameraNameFromGaml(resolved);
		}
		flipped = false;
		data.resetCamera();
		updateSphericalCoordinatesFromLocations();
		recomputeUpVector();
		publishCameraState(true);
		data.setZoomLevel(zoomLevel(), true);
	}

	/** Resynchronizes spherical angles and emits {@link CameraState} when GAML updates camera/rotation dynamically. */
	public synchronized void syncFromData() {
		if (disposed) return;
		final IPoint pos = getPosition();
		final IPoint target = getTarget();
		// Only recompute spherical angles when camera position/target changed externally to preserve flipped-pole state.
		if (pos != null && target != null && (!Double.isFinite(lastPosX) || Math.abs(pos.getX() - lastPosX) > 1e-6d
				|| Math.abs(pos.getY() - lastPosY) > 1e-6d || Math.abs(pos.getZ() - lastPosZ) > 1e-6d
				|| Math.abs(target.getX() - lastTargetX) > 1e-6d || Math.abs(target.getY() - lastTargetY) > 1e-6d
				|| Math.abs(target.getZ() - lastTargetZ) > 1e-6d)) {
			updateSphericalCoordinatesFromLocations();
			recomputeUpVector();
		}
		publishCameraState(false);
	}

	/** Sets the orthographic/frustum scale-lock resize factor and pushes an updated {@link CameraState}. */
	public synchronized void setResizeScaleFactor(final double factor) {
		final double safe = factor > 0d && Double.isFinite(factor) ? factor : 1d;
		if (Math.abs(safe - resizeScaleFactor) > 1e-6d) {
			resizeScaleFactor = safe;
			publishCameraState(true);
		}
	}

	/**
	 * Advances continuous keyboard camera navigation (WASD / Arrow keys). Invoked on the animator thread before each
	 * display pass; only emits a {@link ViewportCommand.UpdateCamera} when movement occurs.
	 */
	public synchronized void tickAnimation() {
		if (disposed || data.isCameraLocked() || keystoneMode) return;
		final double sensitivity = getKeyboardSensitivity();
		boolean changed = false;

		if (goesForward) {
			if (ctrlPressed) {
				orbitVertical(sensitivity, true);
			} else {
				translateCameraFromScreenPlan(0d, flipped ? sensitivity : -sensitivity);
			}
			changed = true;
		}
		if (goesBackward) {
			if (ctrlPressed) {
				orbitVertical(sensitivity, false);
			} else {
				translateCameraFromScreenPlan(0d, flipped ? -sensitivity : sensitivity);
			}
			changed = true;
		}
		if (strafeLeft) {
			if (ctrlPressed) {
				theta += flipped ? -sensitivity : sensitivity;
				updateCartesianCoordinatesFromAngles();
			} else {
				translateCameraFromScreenPlan(flipped ? sensitivity : -sensitivity, 0d);
			}
			changed = true;
		}
		if (strafeRight) {
			if (ctrlPressed) {
				theta += flipped ? sensitivity : -sensitivity;
				updateCartesianCoordinatesFromAngles();
			} else {
				translateCameraFromScreenPlan(flipped ? -sensitivity : sensitivity, 0d);
			}
			changed = true;
		}

		if (changed) {
			recomputeUpVector();
			publishCameraState(false);
		}
	}

	// -------------------------------------------------------------------------
	// Public queries and actions
	// -------------------------------------------------------------------------

	public IPoint getPosition() { return data.getCameraPos(); }

	public IPoint getTarget() { return data.getCameraTarget(); }

	public IPoint getOrientation() { return data.getCameraOrientation(); }

	public synchronized IPoint getUp() { return GamaPointFactory.create(up); }

	public synchronized IPoint getRight() {
		final IPoint orientation = data.getCameraOrientation().normalize();
		return GamaPointFactory.create(
				orientation.getY() * up.getZ() - orientation.getZ() * up.getY(),
				orientation.getZ() * up.getX() - orientation.getX() * up.getZ(),
				orientation.getX() * up.getY() - orientation.getY() * up.getX());
	}

	public IPoint getMousePosition() { return GamaPointFactory.create(mousePosition); }

	public IPoint getLastMousePressedPosition() { return GamaPointFactory.create(lastMousePressedPosition); }

	public IEnvelope getROIEnvelope() { return roiEnvelope; }

	/** Returns whether the given physical framebuffer point falls inside the active ROI envelope. */
	public boolean isPointInsideROI(final double physX, final double physY) {
		return mouseInROI(physX, physY);
	}

	public boolean isStickyROI() { return roiSticky; }

	public void toggleROI() { roiSticky = !roiSticky; }

	public void cancelROI() {
		if (!roiSticky) {
			roiEnvelope = null;
		}
	}

	public boolean isRotating() { return ctrlPressed && mouseLeftPressed && !data.isCameraLocked(); }

	public boolean isKeystoneMode() { return keystoneMode; }

	/** Enables or disables interactive keystone corner editing and pushes {@link ViewportCommand.UpdateKeystone}. */
	public synchronized void setKeystoneMode(final boolean active) {
		if (keystoneMode == active) return;
		keystoneMode = active;
		keystoneSelectedCorner = -1;
		keystoneHoveredCorner = -1;
		if (active) {
			if (onZoomFit != null) {
				onZoomFit.run();
			}
		} else {
			final String def = IKeyword.KEYSTONE + ": " + GamaListFactory
					.createWithoutCasting(Types.POINT, data.getKeystone().toCoordinateArray()).serializeToGaml(false);
			WorkbenchHelper.copy(def);
		}
		publishKeystoneCommand();
	}

	/** Resets all four keystone corners back to identity and notifies {@link GL4Engine}. */
	public synchronized void resetKeystone() {
		final ICoordinates identity = GamaCoordinateSequenceFactory.getKeystoneIdentity();
		data.setKeystone((ICoordinates) identity.copy());
		keystoneSelectedCorner = -1;
		keystoneHoveredCorner = -1;
		publishKeystoneCommand();
	}

	/** Supplies per-frame rotation-helper and keystone overlay state to {@link GL4Graphics}. */
	public GL4Graphics.SurfaceOverlayState getOverlayState() {
		final boolean rotating = isRotating();
		final IPoint target = data.getCameraTarget();
		final float radius = (float) (getMaxEnvDim() * 0.05d);
		return new GL4Graphics.SurfaceOverlayState(rotating,
				target != null ? (float) target.getX() : 0f,
				target != null ? (float) target.getY() : 0f,
				target != null ? (float) target.getZ() : 0f,
				radius, keystoneMode);
	}

	public Double zoomLevel() {
		final double distance = data.getCameraDistance();
		if (distance <= 0d) return 1d;
		return getMaxEnvDim() * data.getCameraDistanceCoefficient() / distance;
	}

	public synchronized void zoom(final double level) {
		if (level <= 0d || !Double.isFinite(level)) return;
		data.setCameraDistance(getMaxEnvDim() * data.getCameraDistanceCoefficient() / level);
		updateCartesianCoordinatesFromAngles();
		recomputeUpVector();
		publishCameraState(true);
	}

	public synchronized void zoom(final boolean in) {
		if (keystoneMode) return;
		final double distance = data.getCameraDistance();
		final double step = distance != 0d ? distance / 10d * GamaPreferences.Displays.OPENGL_ZOOM.getValue() : 0.1d;
		data.setCameraDistance(Math.max(1e-4d, distance + (in ? -step : step)));
		updateCartesianCoordinatesFromAngles();
		recomputeUpVector();
		publishCameraState(true);
		data.setZoomLevel(zoomLevel(), true);
	}

	public synchronized void zoomFocus(final IEnvelope env) {
		if (env == null) return;
		final double extent = env.maxExtent();
		data.setCameraDistance(extent == 0d ? env.getMaxZ() + getMaxEnvDim() / 10d : extent * 1.5d);
		final IPoint centre = env.center();
		// Expects Y-negated renderer coordinates matching CameraHelper.zoomFocus.
		data.setCameraTarget(GamaPointFactory.create(centre.getX(), centre.getY(), centre.getZ()));
		updateCartesianCoordinatesFromAngles();
		recomputeUpVector();
		publishCameraState(true);
		data.setZoomLevel(zoomLevel(), true);
	}

	/**
	 * Intersects the ray through physical framebuffer coordinates {@code (physX, physY)} with the {@code z = 0} world
	 * plane using {@link GL4Engine#getCameraSnapshot()}. Returns renderer (Y-negated) coordinates.
	 */
	public IPoint getWorldPositionFrom(final double physX, final double physY) {
		return getWorldPositionFrom(physX, physY, GamaPointFactory.create(0d, 0d, 0d));
	}

	/**
	 * Intersects the ray through physical framebuffer coordinates {@code (physX, physY)} with the {@code z = 0} world
	 * plane, writing into {@code result} when finite.
	 */
	public IPoint getWorldPositionFrom(final double physX, final double physY, final IPoint result) {
		final CameraSnapshot snap = engine != null ? engine.getCameraSnapshot() : null;
		if (snap == null) return result;
		synchronized (scratchNear) {
			if (!snap.unproject((float) physX, (float) physY, -1.0f, scratchNear)
					|| !snap.unproject((float) physX, (float) physY, 1.0f, scratchFar)) {
				return result;
			}
			final double dz = scratchFar[2] - scratchNear[2];
			if (Math.abs(dz) < 1e-8d || !Double.isFinite(dz)) return result;
			final double t = -scratchNear[2] / dz;
			final double wx = scratchNear[0] + t * (scratchFar[0] - scratchNear[0]);
			final double wy = scratchNear[1] + t * (scratchFar[1] - scratchNear[1]);
			if (!Double.isFinite(wx) || !Double.isFinite(wy)) return result;
			return result.setLocation(wx, wy, 0d);
		}
	}

	/** Cancels in-progress mouse/keyboard gestures whose release may have occurred outside the canvas. */
	public synchronized void cancelInteraction() {
		controlGesture = false;
		ctrlPressed = false;
		shiftPressed = false;
		mouseLeftPressed = false;
		firstTimeMouseDown = true;
		goesForward = false;
		goesBackward = false;
		strafeLeft = false;
		strafeRight = false;
		roiCurrentlyDrawn = false;
		cancelROI();
	}

	// -------------------------------------------------------------------------
	// ICameraHelper
	// -------------------------------------------------------------------------

	@Override
	public Collection<String> getCameraNames() { return data.getCameraNames(); }

	@Override
	public synchronized void setCameraName(final String p) {
		final String resolved = normalizePresetName(p);
		data.setCameraNameFromUser(resolved != null ? resolved : p);
		applyPreset(p);
	}

	@Override
	public String getCameraName() { return data.getCameraName(); }

	@Override
	public boolean isCameraLocked() { return data.isCameraLocked(); }

	@Override
	public boolean isCameraDynamic() { return data.isCameraDynamic(); }

	@Override
	public synchronized void toggleCameraLock() {
		data.setCameraLocked(!data.isCameraLocked());
	}

	@Override
	public String getCameraDefinition() {
		return new StringBuilder(IKeyword.CAMERA).append(" 'default' ").append(IKeyword.LOCATION).append(": ")
				.append(GamaPointFactory.create(data.getCameraPos()).yNegated().withPrecision(4)
						.serializeToGaml(false))
				.append(' ').append(IKeyword.TARGET).append(": ")
				.append(GamaPointFactory.create(data.getCameraTarget()).yNegated().withPrecision(4)
						.serializeToGaml(false))
				.append(';').toString();
	}

	// -------------------------------------------------------------------------
	// NEWT MouseListener
	// -------------------------------------------------------------------------

	@Override
	public void mouseWheelMoved(final MouseEvent e) {
		if (disposed || data.isCameraLocked()) return;
		final float[] rot = e.getRotation();
		if (rot != null && rot.length > 1 && rot[1] != 0f) {
			zoom(rot[1] > 0f);
		}
	}

	@Override
	public void mouseMoved(final MouseEvent e) {
		if (disposed || controlGesture) return;
		final int button = GL4InputController.button(e);
		internalMouseMove(e.getX(), e.getY(), button, button > 0, isControlDown(e), e.isShiftDown());
	}

	@Override
	public void mouseDragged(final MouseEvent e) {
		mouseMoved(e);
	}

	@Override
	public void mouseClicked(final MouseEvent e) {
		if (disposed || isOverDisplayControl(e)) return;
		if (e.getClickCount() == 2) {
			if (keystoneMode) {
				final int corner = hitTestKeystoneCorner(e.getX(), e.getY());
				if (corner != -1) {
					resetKeystoneCorner(corner);
				}
			} else if (onZoomFit != null) {
				onZoomFit.run();
			}
		}
	}

	@Override
	public void mousePressed(final MouseEvent e) {
		if (disposed) return;
		if (e.getButton() == 1 && isOverDisplayControl(e)) {
			controlGesture = true;
			return;
		}
		internalMouseDown(e.getX(), e.getY(), e.getButton(), isControlDown(e), e.isShiftDown());
	}

	@Override
	public void mouseReleased(final MouseEvent e) {
		if (disposed) return;
		if (e.getButton() == 1 && controlGesture) {
			controlGesture = false;
			return;
		}
		internalMouseUp(e.getButton(), e.isShiftDown());
	}

	@Override
	public void mouseEntered(final MouseEvent e) {}

	@Override
	public void mouseExited(final MouseEvent e) {
		cancelInteraction();
	}

	private synchronized void internalMouseDown(final int physX, final int physY, final int button,
			final boolean isCtrl, final boolean isShift) {
		if (firstTimeMouseDown) {
			firstMousePressedPosition.setLocation(physX, physY, 0d);
			firstTimeMouseDown = false;
		}
		if (keystoneMode) {
			if (keystoneSelectedCorner != -1) {
				keystoneSelectedCorner = -1;
				publishKeystoneCommand();
				return;
			}
			final int hit = hitTestKeystoneCorner(physX, physY);
			if (hit != -1) {
				keystoneSelectedCorner = hit;
				publishKeystoneCommand();
			}
		}

		lastMousePressedPosition.setLocation(physX, physY, 0d);
		ctrlPressed = isCtrl;
		shiftPressed = isShift;
		mousePosition.setLocation(physX, physY, 0d);
		getWorldPositionFrom(physX, physY, positionInTheWorld);

		if (button == 3 && !keystoneMode) {
			if (mouseInROI(physX, physY) && onRoiSelected != null) {
				onRoiSelected.accept(roiEnvelope);
			}
			// Picking and standard context menu are handled via GL4InputController -> GL4DisplaySurface.
		} else if (button == 2 && !data.isCameraLocked()) {
			initialize();
		} else if (isShift && button == 1) {
			defineROI(firstMousePressedPosition.getX(), firstMousePressedPosition.getY(), physX, physY);
			roiCurrentlyDrawn = true;
		}
		mouseLeftPressed = button == 1;
	}

	private synchronized void internalMouseMove(final int physX, final int physY, final int button,
			final boolean buttonPressed, final boolean isCtrl, final boolean isShift) {
		if (keystoneMode) {
			final int selected = keystoneSelectedCorner;
			if (selected != -1) {
				final double[] origin = normalizedCoords(mousePosition.getX(), mousePosition.getY());
				final double[] next = normalizedCoords(physX, physY);
				final double dx = next[0] - origin[0];
				final double dy = -(next[1] - origin[1]);
				final IPoint current = data.getKeystone().at(selected);
				data.getKeystone().replaceWith(selected, current.getX() + dx, current.getY() + dy, current.getZ());
				data.setKeystone(data.getKeystone());
				publishKeystoneCommand();
			} else {
				final int hovered = hitTestKeystoneCorner(physX, physY);
				if (hovered != keystoneHoveredCorner) {
					keystoneHoveredCorner = hovered;
					publishKeystoneCommand();
				}
			}
			mousePosition.setLocation(physX, physY, 0d);
			getWorldPositionFrom(physX, physY, positionInTheWorld);
			ctrlPressed = isCtrl;
			shiftPressed = isShift;
			return;
		}

		final double prevX = mousePosition.getX();
		final double prevY = mousePosition.getY();
		mousePosition.setLocation(physX, physY, 0d);
		ctrlPressed = isCtrl;
		shiftPressed = isShift;

		if (!buttonPressed || button != 1) return;
		getWorldPositionFrom(physX, physY, positionInTheWorld);

		// Convert physical pixel deltas to logical units so drag sensitivity matches across 1x/2x monitors.
		final double invDpr = 1.0 / Math.max(1.0, canvas != null ? canvas.getDevicePixelRatio() : 1.0);
		final double dxLogical = (physX - lastMousePressedPosition.getX()) * invDpr;
		final double dyLogical = (physY - lastMousePressedPosition.getY()) * invDpr;

		if (!data.isCameraLocked() && isCtrl) {
			lastMousePressedPosition.setLocation(physX, physY, 0d);
			final double sens = getMouseSensitivity();
			theta -= dxLogical * sens;
			if (dyLogical != 0d) {
				orbitVertical(Math.abs(dyLogical) * sens, dyLogical < 0d);
			}
			updateCartesianCoordinatesFromAngles();
			recomputeUpVector();
			publishCameraState(true);
		} else if (shiftPressed) {
			defineROI(firstMousePressedPosition.getX(), firstMousePressedPosition.getY(), physX, physY);
			roiCurrentlyDrawn = true;
		} else if (mouseInROI(prevX, prevY) && roiEnvelope != null) {
			final IPoint prevWorld = getWorldPositionFrom(prevX, prevY);
			final double dx = positionInTheWorld.getX() - prevWorld.getX();
			final double dy = positionInTheWorld.getY() - prevWorld.getY();
			// Replace with a fresh envelope so concurrent readers never observe an in-place mutation.
			final IEnvelope current = roiEnvelope;
			roiEnvelope = GamaEnvelopeFactory.of(current.getMinX() + dx, current.getMaxX() + dx,
					current.getMinY() + dy, current.getMaxY() + dy, current.getMinZ(), current.getMaxZ());
		} else if (!data.isCameraLocked()) {
			final double panX = flipped ? -dxLogical : dxLogical;
			final double panY = flipped ? -dyLogical : dyLogical;
			translateCameraFromScreenPlan(panX, panY);
			lastMousePressedPosition.setLocation(physX, physY, 0d);
			recomputeUpVector();
			publishCameraState(true);
		}
	}

	private synchronized void internalMouseUp(final int button, final boolean isShift) {
		firstTimeMouseDown = true;
		if (roiCurrentlyDrawn && isShift) {
			finishROISelection();
		}
		if (button == 1) {
			mouseLeftPressed = false;
		}
	}

	// -------------------------------------------------------------------------
	// NEWT KeyListener
	// -------------------------------------------------------------------------

	@Override
	public void keyPressed(final KeyEvent e) {
		if (disposed) return;
		switch (e.getKeySymbol()) {
			case KeyEvent.VK_ESCAPE -> {
				if (escKeyRedefined == null || !escKeyRedefined.getAsBoolean()) {
					ViewsHelper.toggleFullScreenMode();
				}
				return;
			}
			case 'p', 'P' -> {
				if (isControlDown(e)) {
					if (e.isShiftDown()) {
						GAMA.stepFrontmostExperiment(false);
					} else {
						GAMA.startPauseFrontmostExperiment(false);
					}
					return;
				}
			}
			case 'r', 'R' -> {
				if (isControlDown(e)) {
					if (e.isShiftDown()) {
						GAMA.relaunchFrontmostExperiment();
					} else {
						GAMA.reloadFrontmostExperiment(false);
					}
					return;
				}
			}
			case 'x', 'X' -> {
				if (isControlDown(e) && e.isShiftDown()) {
					GAMA.closeAllExperiments(true, false);
					return;
				}
			}
			default -> {}
		}

		synchronized (this) {
			final char ch = Character.toLowerCase(e.getKeyChar());
			if (ch == 'k' && !isControlDown(e)) {
				setKeystoneMode(!keystoneMode);
				return;
			}
			if (keystoneMode) return;

			final boolean canMove = !data.isCameraLocked();
			final boolean arrowsFree = arrowKeysRedefined == null || !arrowKeysRedefined.getAsBoolean()
					|| isControlDown(e) || e.isShiftDown();
			ctrlPressed = isControlDown(e);
			shiftPressed = e.isShiftDown();

			switch (e.getKeyCode()) {
				case KeyEvent.VK_SPACE -> {
					if (canMove) {
						initialize();
					}
				}
				case KeyEvent.VK_LEFT -> {
					if (canMove && arrowsFree) {
						strafeLeft = true;
					}
				}
				case KeyEvent.VK_RIGHT -> {
					if (canMove && arrowsFree) {
						strafeRight = true;
					}
				}
				case KeyEvent.VK_UP -> {
					if (canMove && arrowsFree) {
						goesForward = true;
					}
				}
				case KeyEvent.VK_DOWN -> {
					if (canMove && arrowsFree) {
						goesBackward = true;
					}
				}
				case KeyEvent.VK_W -> {
					if (canMove && !ctrlPressed) {
						goesForward = true;
					}
				}
				case KeyEvent.VK_S -> {
					if (canMove && !ctrlPressed) {
						goesBackward = true;
					}
				}
				case KeyEvent.VK_A -> {
					if (canMove && !ctrlPressed) {
						strafeLeft = true;
					}
				}
				case KeyEvent.VK_D -> {
					if (canMove && !ctrlPressed) {
						strafeRight = true;
					}
				}
				default -> {}
			}

			if (!canMove) return;
			switch (ch) {
				case '+' -> zoom(true);
				case '-' -> zoom(false);
				case '4' -> {
					if (useNumKeys) {
						theta -= 30d;
						updateCartesianCoordinatesFromAngles();
						recomputeUpVector();
						publishCameraState(true);
					}
				}
				case '6' -> {
					if (useNumKeys) {
						theta += 30d;
						updateCartesianCoordinatesFromAngles();
						recomputeUpVector();
						publishCameraState(true);
					}
				}
				case '8' -> {
					if (useNumKeys) {
						orbitVertical(30d, false);
						updateCartesianCoordinatesFromAngles();
						recomputeUpVector();
						publishCameraState(true);
					}
				}
				case '2' -> {
					if (useNumKeys) {
						orbitVertical(30d, true);
						updateCartesianCoordinatesFromAngles();
						recomputeUpVector();
						publishCameraState(true);
					}
				}
				default -> {}
			}
		}
	}

	@Override
	public void keyReleased(final KeyEvent e) {
		if (disposed) return;
		synchronized (this) {
			if (isCameraModifierKey(e.getKeySymbol())) {
				ctrlPressed = false;
			} else {
				ctrlPressed = isControlDown(e);
			}
			shiftPressed = e.isShiftDown();
			switch (e.getKeyCode()) {
				case KeyEvent.VK_LEFT, KeyEvent.VK_A -> strafeLeft = false;
				case KeyEvent.VK_RIGHT, KeyEvent.VK_D -> strafeRight = false;
				case KeyEvent.VK_UP, KeyEvent.VK_W -> goesForward = false;
				case KeyEvent.VK_DOWN, KeyEvent.VK_S -> goesBackward = false;
				case KeyEvent.VK_SHIFT -> {
					shiftPressed = false;
					finishROISelection();
				}
				default -> {}
			}
		}
	}

	// -------------------------------------------------------------------------
	// Internal geometry, ROI, keystone, and protocol helpers
	// -------------------------------------------------------------------------

	private void updateCartesianCoordinatesFromAngles() {
		theta = theta % 360d;
		phi = phi % 360d;
		if (phi <= 0d) {
			phi = 0.001d;
		} else if (phi >= 180d) {
			phi = 179.999d;
		}
		final double tr = theta * Maths.toRad;
		final double pr = phi * Maths.toRad;
		final double cosT = Math.cos(tr);
		final double sinT = Math.sin(tr);
		final double cosP = Math.cos(pr);
		final double sinP = Math.sin(pr);
		final double radius = data.getCameraDistance();
		final IPoint target = getTarget();
		data.setCameraPos(GamaPointFactory.create(radius * cosT * sinP + target.getX(),
				radius * sinT * sinP + target.getY(), radius * cosP + target.getZ()));
	}

	private void updateSphericalCoordinatesFromLocations() {
		final IPoint p = getPosition();
		final IPoint t = getTarget();
		final double dist = data.getCameraDistance();
		if (p == null || t == null || dist <= 0d) return;
		theta = Maths.toDeg * Math.atan2(p.getY() - t.getY(), p.getX() - t.getX());
		if (theta == 0d) {
			theta = -90d;
		}
		final double cosPhi = Math.clamp((p.getZ() - t.getZ()) / dist, -1d, 1d);
		phi = Maths.toDeg * Math.acos(cosPhi);
	}

	private void recomputeUpVector() {
		final double tr = theta * Maths.toRad;
		final double pr = phi * Maths.toRad;
		final double cp = Math.cos(pr);
		double ux = -Math.cos(tr) * cp;
		double uy = -Math.sin(tr) * cp;
		double uz = Math.sin(pr);
		if (flipped) {
			ux = -ux;
			uy = -uy;
			uz = -uz;
		}
		up.setLocation(ux, uy, uz);
	}

	private void orbitVertical(final double deltaDeg, final boolean increasePhi) {
		final boolean stepUp = flipped ? !increasePhi : increasePhi;
		if (stepUp) {
			if (phi + deltaDeg < 180d) {
				phi += deltaDeg;
			} else {
				phi = 360d - phi - deltaDeg;
				flipped = !flipped;
				theta += 180d;
			}
		} else {
			if (phi - deltaDeg > 0d) {
				phi -= deltaDeg;
			} else {
				phi = -phi + deltaDeg;
				flipped = !flipped;
				theta += 180d;
			}
		}
	}

	private void translateCameraFromScreenPlan(final double dxScreen, final double dyScreen) {
		final double tr = theta * Maths.toRad;
		final double pr = phi * Maths.toRad;
		final double tx = -Math.sin(tr);
		final double ty = Math.cos(tr);
		final double tRatio = dxScreen / (tx * tx + ty * ty);

		final double px = Math.cos(tr) * Math.cos(pr);
		final double py = Math.sin(tr) * Math.cos(pr);
		final double pz = -Math.sin(pr);
		final double pRatio = dyScreen / (px * px + py * py + pz * pz);

		final double wx = tx * tRatio + px * pRatio;
		final double wy = ty * tRatio + py * pRatio;
		final double scale = data.getCameraDistance() / 1000d;

		final IPoint pos = getPosition();
		final IPoint target = getTarget();
		data.setCameraPos(GamaPointFactory.create(pos.getX() - wx * scale, pos.getY() - wy * scale, pos.getZ()));
		data.setCameraTarget(
				GamaPointFactory.create(target.getX() - wx * scale, target.getY() - wy * scale, target.getZ()));
		updateSphericalCoordinatesFromLocations();
	}

	private void publishCameraState(final boolean requestFrameIfPaused) {
		if (engine == null || disposed) return;
		final IPoint pos = getPosition();
		final IPoint target = getTarget();
		if (pos != null) {
			lastPosX = pos.getX();
			lastPosY = pos.getY();
			lastPosZ = pos.getZ();
		}
		if (target != null) {
			lastTargetX = target.getX();
			lastTargetY = target.getY();
			lastTargetZ = target.getZ();
		}
		final CameraState state = buildCameraState();
		engine.enqueueCommand(new ViewportCommand.UpdateCamera(state));
		if (requestFrameIfPaused && canvas != null) {
			final GL4Animator anim = canvas.getAnimator();
			if (anim == null || anim.isPaused()) {
				canvas.requestFrame();
			}
		}
	}

	private CameraState buildCameraState() {
		final IPoint pos = getPosition();
		final IPoint target = getTarget();
		final double maxEnvDim = getMaxEnvDim();
		final boolean ortho = data.isOrtho();
		final double baseDist = Math.max(1e-6d, maxEnvDim * data.getCameraDistanceCoefficient());
		final float orthoZoom = ortho ? (float) Math.max(1e-4d, data.getCameraDistance() / baseDist) : 1f;
		final float fov = data.getCameraLens() > 0d ? (float) data.getCameraLens() : 45f;

		final boolean hasRot = data.hasRotation();
		final IPoint rotAxis = hasRot ? data.getRotationAxis() : null;
		final IPoint rotCenter = hasRot ? data.getRotationCenter() : null;
		final float rotAngle = hasRot ? (float) data.getRotationAngle() : 0f;

		return new CameraState(
				pos != null ? (float) pos.getX() : 0f,
				pos != null ? (float) pos.getY() : 0f,
				pos != null ? (float) pos.getZ() : 100f,
				target != null ? (float) target.getX() : 0f,
				target != null ? (float) target.getY() : 0f,
				target != null ? (float) target.getZ() : 0f,
				(float) up.getX(), (float) up.getY(), (float) up.getZ(),
				fov, (float) data.getzNear(), (float) data.getzFar(),
				ortho, orthoZoom, (float) resizeScaleFactor,
				hasRot, rotAngle,
				rotAxis != null ? (float) rotAxis.getX() : 0f,
				rotAxis != null ? (float) rotAxis.getY() : 0f,
				rotAxis != null ? (float) rotAxis.getZ() : 1f,
				rotCenter != null ? (float) rotCenter.getX() : 0f,
				rotCenter != null ? (float) rotCenter.getY() : 0f,
				rotCenter != null ? (float) rotCenter.getZ() : 0f);
	}

	private void publishKeystoneCommand() {
		if (engine == null || disposed) return;
		final float[] corners = new float[8];
		final ICoordinates coords = data.getKeystone();
		if (coords != null && coords.size() >= 4) {
			for (int i = 0; i < 4; i++) {
				final IPoint p = coords.at(i);
				corners[i * 2] = p != null ? (float) p.getX() : IDENTITY_KEYSTONE[i * 2];
				corners[i * 2 + 1] = p != null ? (float) p.getY() : IDENTITY_KEYSTONE[i * 2 + 1];
			}
		} else {
			System.arraycopy(IDENTITY_KEYSTONE, 0, corners, 0, 8);
		}
		engine.enqueueCommand(new ViewportCommand.UpdateKeystone(corners, keystoneMode, keystoneSelectedCorner,
				keystoneHoveredCorner));
		if (canvas != null) {
			final GL4Animator anim = canvas.getAnimator();
			if (anim == null || anim.isPaused()) {
				canvas.requestFrame();
			}
		}
	}

	private void resetKeystoneCorner(final int corner) {
		final IPoint id = GamaCoordinateSequenceFactory.getKeystoneIdentity().at(corner);
		data.getKeystone().replaceWith(corner, id.getX(), id.getY(), id.getZ());
		data.setKeystone(data.getKeystone());
		keystoneSelectedCorner = -1;
		keystoneHoveredCorner = -1;
		publishKeystoneCommand();
	}

	private int hitTestKeystoneCorner(final int physX, final int physY) {
		final int w = canvas != null ? canvas.getSurfaceWidth() : 0;
		final int h = canvas != null ? canvas.getSurfaceHeight() : 0;
		if (w <= 0 || h <= 0) return -1;
		// Matches KeystoneHelper corner indexing: 0=bottom-left, 1=top-left, 2=top-right, 3=bottom-right.
		if (physX < w / 2d) return physY < h / 2d ? 1 : 0;
		return physY < h / 2d ? 2 : 3;
	}

	private double[] normalizedCoords(final double physX, final double physY) {
		final int w = canvas != null && canvas.getSurfaceWidth() > 0 ? canvas.getSurfaceWidth() : 1;
		final int h = canvas != null && canvas.getSurfaceHeight() > 0 ? canvas.getSurfaceHeight() : 1;
		return new double[] { physX / w, physY / h };
	}

	private void defineROI(final double startPhysX, final double startPhysY, final double endPhysX,
			final double endPhysY) {
		final IPoint start = getWorldPositionFrom(startPhysX, startPhysY);
		final IPoint end = getWorldPositionFrom(endPhysX, endPhysY);
		roiEnvelope = GamaEnvelopeFactory.of(start.getX(), end.getX(), start.getY(), end.getY(), 0d,
				getMaxEnvDim() / 20d);
	}

	private void finishROISelection() {
		if (!roiCurrentlyDrawn) return;
		roiCurrentlyDrawn = false;
		final IEnvelope env = roiEnvelope;
		if (env != null && onRoiSelected != null) {
			onRoiSelected.accept(env);
		}
	}

	private boolean mouseInROI(final double physX, final double physY) {
		final IEnvelope env = roiEnvelope;
		if (env == null) return false;
		final IPoint p = getWorldPositionFrom(physX, physY);
		return env.intersects(p);
	}

	private boolean isOverDisplayControl(final MouseEvent e) {
		if (isOverDisplayControl == null || canvas == null) return false;
		final int[] logical = canvas.toLogicalUnits(e.getX(), e.getY());
		return isOverDisplayControl.test(logical[0], logical[1]);
	}

	private double getMaxEnvDim() { return data != null ? Math.max(1d, data.getMaxEnvDim()) : 100d; }

	private double getKeyboardSensitivity() { return GamaPreferences.Displays.OPENGL_KEYBOARD.getValue(); }

	private double getMouseSensitivity() { return GamaPreferences.Displays.OPENGL_MOUSE.getValue(); }

	private static boolean isControlDown(final InputEvent e) {
		return SystemInfo.isMac() ? e.isMetaDown() : e.isControlDown();
	}

	private static boolean isCameraModifierKey(final short key) {
		return key == (SystemInfo.isMac() ? KeyEvent.VK_META : KeyEvent.VK_CONTROL);
	}

	private static String normalizePresetName(final String name) {
		if (name == null) return null;
		final String trimmed = name.trim();
		final String key = trimmed.startsWith("#") ? trimmed.substring(1).toLowerCase(Locale.ROOT)
				: trimmed.toLowerCase(Locale.ROOT).replace(' ', '_');
		return switch (key) {
			case "from_above" -> ICameraDefinition.from_above;
			case "from_left" -> ICameraDefinition.from_left;
			case "from_right" -> ICameraDefinition.from_right;
			case "from_front" -> ICameraDefinition.from_front;
			case "from_up_front" -> ICameraDefinition.from_up_front;
			case "from_up_left" -> ICameraDefinition.from_up_left;
			case "from_up_right" -> ICameraDefinition.from_up_right;
			case "isometric" -> ICameraDefinition.isometric;
			default -> trimmed;
		};
	}
}
