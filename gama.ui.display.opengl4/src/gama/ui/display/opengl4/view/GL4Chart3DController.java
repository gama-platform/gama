/*******************************************************************************************************
 *
 * GL4Chart3DController.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.jogamp.newt.event.MouseEvent;

import gama.ui.display.opengl4.protocol.Chart3DViewState;
import gama.ui.display.opengl4.protocol.ViewportCommand;
import gama.ui.display.opengl4.renderer.GL4Engine;
import gama.ui.display.opengl4.renderer.passes.Chart3DPass;

/**
 * Per-chart interactive 3D manipulation controller for OpenGL 4 displays.
 *
 * <p>
 * Allows users to orbit any 3D chart directly with plain left-drag (no {@code Ctrl} modifier required), pan with
 * right-drag or {@code Shift}+left-drag, zoom smoothly with the mouse wheel, double-click to reset, click floating
 * hover toolbar presets ({@code Iso}, {@code Top}, {@code Front}, {@code Side}, {@code Ortho}, {@code Wire},
 * {@code Reset}), and spin multiple 3D charts independently inside the same display — all at 60+ FPS even while paused.
 * </p>
 */
public final class GL4Chart3DController {

	/** Active screen-space sub-viewport and lightweight picking payload of one 3D chart layer. */
	public record Chart3DRegion(int layerId, float screenX, float screenY, float plotW, float plotH, boolean isPie,
			float[] pickCenters4, String[] pickLabels) {

		boolean contains(final float lx, final float ly) {
			return lx >= screenX && lx <= screenX + plotW && ly >= screenY && ly <= screenY + plotH;
		}
	}

	private static final class LiveState {
		final int layerId;
		final boolean isPie;
		float az, el, dist, panX, panY;
		float velAz, velEl;
		boolean ortho, wireframe;
		boolean hovered;
		int hoveredButton = -1;

		boolean animatingPreset;
		float targetAz, targetEl, targetDist, targetPanX, targetPanY;

		LiveState(final int layerId, final boolean isPie) {
			this.layerId = layerId;
			this.isPie = isPie;
			final Chart3DViewState def = Chart3DViewState.defaultFor(layerId, isPie);
			this.az = def.azimuthDeg();
			this.el = def.elevationDeg();
			this.dist = def.distance();
		}

		Chart3DViewState snapshot() {
			return new Chart3DViewState(layerId, az, el, dist, panX, panY, ortho, wireframe, hovered, hoveredButton);
		}
	}

	private final GL4Engine engine;
	private final GL4Canvas canvas;

	private final Map<Integer, Chart3DRegion> regions = new ConcurrentHashMap<>();
	private final Map<Integer, LiveState> states = new ConcurrentHashMap<>();

	private int activeDragLayerId = Integer.MIN_VALUE;
	private int activeDragButton = 0;
	private boolean activeDragPan;
	private float lastLogicalX;
	private float lastLogicalY;
	private long lastTickNanos;

	private volatile String latestHoverText = "";

	// Scratch matrices for synchronous CPU 3D hover picking
	private final Matrix4f pickView = new Matrix4f();
	private final Matrix4f pickProj = new Matrix4f();
	private final Matrix4f pickMvp = new Matrix4f();
	private final Vector3f pickEye = new Vector3f();
	private final Vector4f pickVec = new Vector4f();

	public GL4Chart3DController(final GL4Engine engine, final GL4Canvas canvas) {
		this.engine = engine;
		this.canvas = canvas;
	}

	/** Replaces the active 3D chart regions reported by the latest scene encoding pass. */
	public void updateRegions(final Map<Integer, Chart3DRegion> nextRegions) {
		regions.clear();
		if (nextRegions != null && !nextRegions.isEmpty()) {
			regions.putAll(nextRegions);
		}
		// Prune states for removed chart layers
		states.keySet().removeIf(id -> !regions.containsKey(id));
	}

	/** Returns the latest hovered 3D item readout (or empty string if none). */
	public String getLatestHoverText() { return latestHoverText; }

	/** Returns {@code true} if the given logical window coordinate lies inside an active 3D chart region. */
	public boolean isPointInChart3D(final float logicalX, final float logicalY) {
		return findRegion(logicalX, logicalY) != null;
	}

	/** Returns {@code true} while release inertia or preset animation is active. */
	public boolean isAnimating() {
		for (final LiveState st : states.values()) {
			if (st.animatingPreset || Math.abs(st.velAz) > 0.04f || Math.abs(st.velEl) > 0.04f) {
				return true;
			}
		}
		return false;
	}

	/** Advances smooth release inertia and 250 ms view-preset transitions before each GL frame. */
	public void tickAnimation() {
		final long now = System.nanoTime();
		final float dt = lastTickNanos == 0L ? 0.016f : Math.clamp((now - lastTickNanos) * 1e-9f, 0.001f, 0.05f);
		lastTickNanos = now;

		boolean changed = false;
		for (final LiveState st : states.values()) {
			boolean dirty = false;
			if (st.animatingPreset) {
				final float alpha = 1f - (float) Math.exp(-14.0 * dt);
				st.az = lerpAngle(st.az, st.targetAz, alpha);
				st.el += (st.targetEl - st.el) * alpha;
				st.dist += (st.targetDist - st.dist) * alpha;
				st.panX += (st.targetPanX - st.panX) * alpha;
				st.panY += (st.targetPanY - st.panY) * alpha;
				if (Math.abs(angleDiff(st.az, st.targetAz)) < 0.15f && Math.abs(st.el - st.targetEl) < 0.15f
						&& Math.abs(st.dist - st.targetDist) < 0.005f && Math.abs(st.panX - st.targetPanX) < 0.002f
						&& Math.abs(st.panY - st.targetPanY) < 0.002f) {
					st.az = st.targetAz;
					st.el = st.targetEl;
					st.dist = st.targetDist;
					st.panX = st.targetPanX;
					st.panY = st.targetPanY;
					st.animatingPreset = false;
				}
				dirty = true;
			} else if (activeDragLayerId != st.layerId && (Math.abs(st.velAz) > 0.04f || Math.abs(st.velEl) > 0.04f)) {
				st.az = wrapAngle(st.az + st.velAz * dt * 60f);
				st.el = Math.clamp(st.el + st.velEl * dt * 60f, -88f, 88f);
				final float damp = (float) Math.exp(-7.5 * dt);
				st.velAz *= damp;
				st.velEl *= damp;
				if (Math.abs(st.velAz) <= 0.04f) st.velAz = 0f;
				if (Math.abs(st.velEl) <= 0.04f) st.velEl = 0f;
				dirty = true;
			}
			if (dirty) {
				publish(st);
				changed = true;
			}
		}
		if (changed && canvas != null) {
			canvas.requestFrame();
		}
	}

	// -------------------------------------------------------------------------
	// NEWT Mouse Event Interception (called before GL4CameraController)
	// -------------------------------------------------------------------------

	public boolean handleMousePressed(final MouseEvent e) {
		if (regions.isEmpty()) return false;
		final float[] p = toLogical(e);
		final Chart3DRegion reg = findRegion(p[0], p[1]);
		if (reg == null) return false;

		final LiveState st = stateFor(reg);
		final int btn = Chart3DPass.hitTestToolbar(reg.screenX(), reg.screenY(), reg.plotW(), reg.plotH(), p[0], p[1],
				!reg.isPie());
		if (btn >= 0 && e.getButton() == 1) {
			applyToolbarAction(st, btn);
			return true;
		}

		activeDragLayerId = reg.layerId();
		activeDragButton = e.getButton();
		activeDragPan = e.getButton() == 3 || e.isShiftDown();
		lastLogicalX = p[0];
		lastLogicalY = p[1];
		st.animatingPreset = false;
		st.velAz = 0f;
		st.velEl = 0f;
		st.hovered = true;
		publish(st);
		return true;
	}

	public boolean handleMouseDragged(final MouseEvent e) {
		if (activeDragLayerId == Integer.MIN_VALUE) return false;
		final Chart3DRegion reg = regions.get(activeDragLayerId);
		if (reg == null) {
			activeDragLayerId = Integer.MIN_VALUE;
			return false;
		}
		final LiveState st = stateFor(reg);
		final float[] p = toLogical(e);
		final float dx = p[0] - lastLogicalX;
		final float dy = p[1] - lastLogicalY;
		lastLogicalX = p[0];
		lastLogicalY = p[1];

		if (activeDragPan) {
			final float panScale = st.dist / Math.max(120f, Math.min(reg.plotW(), reg.plotH()));
			st.panX = Math.clamp(st.panX + dx * panScale, -0.85f, 0.85f);
			st.panY = Math.clamp(st.panY - dy * panScale, -0.85f, 0.85f);
		} else {
			final float dAz = -dx * 0.45f;
			final float dEl = dy * 0.40f;
			st.az = wrapAngle(st.az + dAz);
			st.el = Math.clamp(st.el + dEl, -88f, 88f);
			st.velAz = dAz * 0.65f;
			st.velEl = dEl * 0.65f;
		}
		publish(st);
		return true;
	}

	public boolean handleMouseReleased(final MouseEvent e) {
		if (activeDragLayerId == Integer.MIN_VALUE) return false;
		if (activeDragButton == 0 || e.getButton() == activeDragButton) {
			activeDragLayerId = Integer.MIN_VALUE;
			activeDragButton = 0;
			if (canvas != null) canvas.requestFrame();
		}
		return true;
	}

	public boolean handleMouseMoved(final MouseEvent e) {
		if (regions.isEmpty()) return false;
		final float[] p = toLogical(e);
		final Chart3DRegion hit = findRegion(p[0], p[1]);
		boolean anyChanged = false;

		for (final Chart3DRegion reg : regions.values()) {
			final LiveState st = stateFor(reg);
			final boolean isHit = hit != null && reg.layerId() == hit.layerId();
			final int btn = isHit ? Chart3DPass.hitTestToolbar(reg.screenX(), reg.screenY(), reg.plotW(), reg.plotH(),
					p[0], p[1], !reg.isPie()) : -1;
			if (st.hovered != isHit || st.hoveredButton != btn) {
				st.hovered = isHit;
				st.hoveredButton = btn;
				publish(st);
				anyChanged = true;
			}
		}

		if (hit != null) {
			latestHoverText = compute3DHoverText(hit, stateFor(hit), p[0], p[1]);
			return true;
		}
		if (anyChanged) {
			latestHoverText = "";
		}
		return false;
	}

	public boolean handleMouseExited() {
		activeDragLayerId = Integer.MIN_VALUE;
		latestHoverText = "";
		boolean changed = false;
		for (final LiveState st : states.values()) {
			if (st.hovered || st.hoveredButton != -1) {
				st.hovered = false;
				st.hoveredButton = -1;
				publish(st);
				changed = true;
			}
		}
		return changed;
	}

	public boolean handleMouseWheelMoved(final MouseEvent e) {
		if (regions.isEmpty()) return false;
		final float[] p = toLogical(e);
		final Chart3DRegion reg = findRegion(p[0], p[1]);
		if (reg == null) return false;
		final float[] rot = e.getRotation();
		if (rot != null && rot.length > 1 && rot[1] != 0f && Float.isFinite(rot[1])) {
			final LiveState st = stateFor(reg);
			st.animatingPreset = false;
			final float factor = (float) Math.pow(0.90, rot[1]);
			st.dist = Math.clamp(st.dist * factor, 1.15f, 6.5f);
			publish(st);
		}
		return true;
	}

	public boolean handleMouseClicked(final MouseEvent e) {
		if (regions.isEmpty()) return false;
		final float[] p = toLogical(e);
		final Chart3DRegion reg = findRegion(p[0], p[1]);
		if (reg == null) return false;
		if (e.getClickCount() == 2 && e.getButton() == 1) {
			applyToolbarAction(stateFor(reg), Chart3DPass.BTN_RESET);
			return true;
		}
		return Chart3DPass.hitTestToolbar(reg.screenX(), reg.screenY(), reg.plotW(), reg.plotH(), p[0], p[1],
				!reg.isPie()) >= 0;
	}

	private void applyToolbarAction(final LiveState st, final int btn) {
		st.velAz = 0f;
		st.velEl = 0f;
		final Chart3DViewState def = Chart3DViewState.defaultFor(st.layerId, st.isPie);
		switch (btn) {
			case Chart3DPass.BTN_ISO -> animateTo(st, def.azimuthDeg(), def.elevationDeg(), st.dist, 0f, 0f);
			case Chart3DPass.BTN_TOP -> animateTo(st, 0f, 88f, st.dist, 0f, 0f);
			case Chart3DPass.BTN_FRONT -> animateTo(st, 0f, 0f, st.dist, 0f, 0f);
			case Chart3DPass.BTN_SIDE -> animateTo(st, 90f, 0f, st.dist, 0f, 0f);
			case Chart3DPass.BTN_ORTHO -> {
				st.ortho = !st.ortho;
				publish(st);
			}
			case Chart3DPass.BTN_WIRE -> {
				st.wireframe = !st.wireframe;
				publish(st);
			}
			case Chart3DPass.BTN_RESET -> animateTo(st, def.azimuthDeg(), def.elevationDeg(), def.distance(), 0f, 0f);
			default -> {}
		}
	}

	private void animateTo(final LiveState st, final float az, final float el, final float dist, final float panX,
			final float panY) {
		st.targetAz = az;
		st.targetEl = el;
		st.targetDist = dist;
		st.targetPanX = panX;
		st.targetPanY = panY;
		st.animatingPreset = true;
		if (canvas != null) canvas.requestFrame();
	}

	private String compute3DHoverText(final Chart3DRegion reg, final LiveState st, final float mx, final float my) {
		final float[] centers = reg.pickCenters4();
		final String[] labels = reg.pickLabels();
		if (centers == null || labels == null || labels.length == 0) return "";
		final int count = Math.min(labels.length, centers.length / 4);
		if (count <= 0) return "";

		Chart3DPass.buildMatrices(st.snapshot(), reg.plotW(), reg.plotH(), pickView, pickProj, pickMvp, pickEye);
		float bestDistSq = 24f * 24f;
		float bestDepth = Float.POSITIVE_INFINITY;
		String bestLabel = "";

		for (int i = 0; i < count; i++) {
			final float cx = centers[i * 4];
			final float cy = centers[i * 4 + 1];
			final float cz = centers[i * 4 + 2];
			final float radPx = Math.max(8f, centers[i * 4 + 3]);
			pickVec.set(cx, cy, cz, 1f).mul(pickMvp);
			if (pickVec.w <= 1e-5f) continue;
			final float sx = reg.screenX() + (pickVec.x / pickVec.w * 0.5f + 0.5f) * reg.plotW();
			final float sy = reg.screenY() + (0.5f - pickVec.y / pickVec.w * 0.5f) * reg.plotH();
			final float dx = mx - sx;
			final float dy = my - sy;
			final float d2 = dx * dx + dy * dy;
			final float ndcZ = pickVec.z / pickVec.w;
			if (d2 <= radPx * radPx && (d2 < bestDistSq * 0.85f || (d2 <= bestDistSq && ndcZ < bestDepth))) {
				bestDistSq = d2;
				bestDepth = ndcZ;
				bestLabel = labels[i];
			}
		}
		return bestLabel != null ? bestLabel : "";
	}

	private void publish(final LiveState st) {
		if (engine != null) {
			engine.enqueueCommand(new ViewportCommand.UpdateChart3DView(st.snapshot()));
		}
		if (canvas != null) {
			canvas.requestFrame();
		}
	}

	private LiveState stateFor(final Chart3DRegion reg) {
		return states.computeIfAbsent(reg.layerId(), id -> new LiveState(id, reg.isPie()));
	}

	private Chart3DRegion findRegion(final float lx, final float ly) {
		for (final Chart3DRegion reg : regions.values()) {
			if (reg.contains(lx, ly)) return reg;
		}
		return null;
	}

	private float[] toLogical(final MouseEvent e) {
		if (canvas != null && canvas.getNEWTWindow() != null && canvas.getNEWTWindow().isNativeValid()) {
			final int[] l = canvas.getNEWTWindow().convertToWindowUnits(new int[] { e.getX(), e.getY() });
			if (l != null && l.length >= 2) return new float[] { l[0], l[1] };
		}
		return new float[] { e.getX(), e.getY() };
	}

	private static float wrapAngle(float deg) {
		deg %= 360f;
		if (deg > 180f) deg -= 360f;
		if (deg < -180f) deg += 360f;
		return deg;
	}

	private static float angleDiff(final float a, final float b) {
		return wrapAngle(b - a);
	}

	private static float lerpAngle(final float from, final float to, final float alpha) {
		return wrapAngle(from + angleDiff(from, to) * alpha);
	}
}
