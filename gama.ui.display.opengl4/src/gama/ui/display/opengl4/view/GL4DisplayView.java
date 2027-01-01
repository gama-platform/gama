/*******************************************************************************************************
 *
 * GL4DisplayView.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.view;

import java.util.function.UnaryOperator;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.DisposeEvent;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.ToolItem;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.runtime.SystemInfo;
import gama.api.utils.interfaces.IDisposable;
import gama.ui.display.opengl4.producer.GL4Graphics;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.experiment.views.displays.LayeredDisplayView;
import gama.ui.shared.menus.GamaMenu;
import gama.ui.shared.resources.IGamaIcons;
import gama.ui.shared.utils.LaunchingOverlay;
import gama.ui.shared.views.toolbar.GamaToolbar2;
import gama.ui.shared.views.toolbar.ScaleLockable;

/**
 * Standalone Eclipse view hosting a {@link GL4DisplaySurface} and {@link GL4Canvas}.
 *
 * <p>
 * Retains the existing {@code OpenGLDisplayView2} Eclipse view ID for seamless cutover in Task 17.
 * </p>
 */
public class GL4DisplayView extends LayeredDisplayView implements ScaleLockable {

	/** Eclipse view ID shared with the core-profile display registration. */
	public static final String ID = "gama.ui.application.view.OpenGLDisplayView2";

	/** Lazily installs {@link GL4InputController} once the native NEWT window exists. */
	private final class DeferredMultiListener implements IDisposable {

		private IDisposable delegate;

		void ensureInstalled() {
			final GL4Canvas glCanvas = getGLCanvas();
			if (delegate != null || glCanvas == null || glCanvas.getNEWTWindow() == null) return;
			final GL4DisplaySurface surface = getDisplaySurface();
			if (surface == null) return;
			delegate = new GL4InputController(decorator, surface, glCanvas.getNEWTWindow(),
					surface.getCameraController()::cancelInteraction);
		}

		@Override
		public void dispose() {
			if (delegate != null) {
				delegate.dispose();
				delegate = null;
			}
		}
	}

	private static final float DEFAULT_AO_INTENSITY = 0.65f;
	private static final float DEFAULT_BLOOM_INTENSITY = 0.5f;
	private static final float DEFAULT_FOG_DENSITY = 0.5f;
	private static final int DEFAULT_TOON_BANDS = 4;
	private static final float DEFAULT_RIM_INTENSITY = 0.45f;
	private static final float DEFAULT_VIGNETTE = 0.35f;
	private static final float DEFAULT_DOF_STRENGTH = 0.5f;

	private final DeferredMultiListener deferredMultiListener = new DeferredMultiListener();
	private boolean hiddenForLaunchOverlay;
	private float lastAoIntensity = DEFAULT_AO_INTENSITY;
	private float lastBloomIntensity = DEFAULT_BLOOM_INTENSITY;
	private int lastOutlineRgba = EffectSettings.DEFAULT_OUTLINE_RGBA;
	private float lastFogDensity = DEFAULT_FOG_DENSITY;
	private int lastFogRgba = 0;
	private int lastToonBands = DEFAULT_TOON_BANDS;
	private float lastRimIntensity = DEFAULT_RIM_INTENSITY;
	private int lastRimRgba = 0;
	private float lastVignette = DEFAULT_VIGNETTE;
	private float lastDofStrength = DEFAULT_DOF_STRENGTH;
	private int lastGroundRgba = EffectSettings.DEFAULT_GROUND_AMBIENT_RGBA;
	private Menu effectsMenu;

	@Override
	public GL4DisplaySurface getDisplaySurface() { return (GL4DisplaySurface) super.getDisplaySurface(); }

	@Override
	protected Composite createSurfaceComposite(final Composite parent) {
		final GL4DisplaySurface surface = (GL4DisplaySurface) GAMA.getGui().createDisplaySurfaceFor(getOutput(),
				parent);
		surfaceComposite = surface.getCanvas();
		LaunchingOverlay.suppressNativeDisplayIfLaunching(this);
		surface.outputReloaded();
		return surfaceComposite;
	}

	protected GL4Canvas getGLCanvas() { return (GL4Canvas) surfaceComposite; }

	@Override
	public boolean isOpenGL() { return true; }

	@Override
	public Control[] getZoomableControls() { return surfaceComposite.getChildren(); }

	@Override
	public boolean zoomWhenScrolling() {
		// GL4CameraController handles NEWT wheel scrolling directly with smooth velocity-based zoom.
		return false;
	}

	@Override
	public boolean forceOverlayVisibility() {
		final GL4DisplaySurface surface = getDisplaySurface();
		return surface != null && surface.getROIDimensions() != null;
	}

	@Override
	public IDisposable getMultiListener() { return deferredMultiListener; }

	@Override
	public void hideCanvas() {
		hiddenForLaunchOverlay |= LaunchingOverlay.isLaunchOverlayVisible();
		final GL4Canvas canvas = getGLCanvas();
		if (canvas != null) {
			canvas.pauseAnimator();
			canvas.setVisible(false);
		}
	}

	@Override
	public void showCanvas() {
		if (LaunchingOverlay.suppressNativeDisplayIfLaunching(this)) return;
		final GL4Canvas canvas = getGLCanvas();
		if (canvas == null) return;
		final boolean wasVisible = canvas.getVisibleStatus();
		final boolean restoringAfterLaunchOverlay = hiddenForLaunchOverlay
				&& !LaunchingOverlay.isLaunchOverlayVisible();
		hiddenForLaunchOverlay = false;
		canvas.setVisible(true);
		canvas.startAnimator();
		final boolean firstShow = canvas.consumeNativePeerJustCreated();
		deferredMultiListener.ensureInstalled();
		// Prevents JOGL views from floating over Java2D views created before (needed on macOS and Windows).
		final boolean needsReparenting = !firstShow && (isFullScreen() || !restoringAfterLaunchOverlay)
				|| isFullScreen() && canvas.needsNativePeerReparenting();
		if (!wasVisible && needsReparenting && (SystemInfo.isMac() || SystemInfo.isWindows())) {
			canvas.reparentWindow();
		}
	}

	@Override
	public void focusCanvas() {
		final GL4Canvas canvas = getGLCanvas();
		if (canvas != null) {
			canvas.setFocus();
		}
	}

	@Override
	public void ownCreatePartControl(final Composite c) {
		super.ownCreatePartControl(c);
		final Composite sc = getSurfaceComposite();
		if (sc != null && !sc.isDisposed()) {
			sc.forceFocus();
		}
	}

	@Override
	public ICameraHelper getCameraHelper() {
		final GL4DisplaySurface surface = getDisplaySurface();
		return surface != null ? surface.getCameraController() : NULL_CAMERA;
	}

	@Override
	public boolean hasCameras() { return true; }

	@Override
	public boolean is2D() { return false; }

	@Override
	public boolean isCameraLocked() { return getCameraHelper().isCameraLocked(); }

	@Override
	public boolean isCameraDynamic() { return getCameraHelper().isCameraDynamic(); }

	@Override
	public boolean isScaleLocked() {
		final GL4DisplaySurface surface = getDisplaySurface();
		return surface != null && surface.isScaleLocked();
	}

	@Override
	public void toggleScaleLock() {
		final GL4DisplaySurface surface = getDisplaySurface();
		if (surface != null) {
			surface.toggleScaleLock();
		}
	}

	@Override
	protected void contributeRendererToolbar(final GamaToolbar2 tb) {
		tb.menuItem(IGamaIcons.DISPLAY_TOOLBAR_EFFECTS, "", "OpenGL Effects", trigger -> {
			if (tb.isDisposed()) return;
			final Control rightTb = tb.getToolbar(SWT.RIGHT);
			if (rightTb == null || rightTb.isDisposed()) return;
			final GL4DisplaySurface surface = getDisplaySurface();
			if (surface == null || surface.isDisposed()) return;
			// Replace and dispose any prior popup instead of leaking Shell-owned Menu handles on every click.
			disposeEffectsMenu();
			effectsMenu = new Menu(rightTb.getShell(), SWT.POP_UP);
			final EffectSettings current = surface.getEffectSettings();
			if (current.aoIntensity() > 0f) {
				lastAoIntensity = current.aoIntensity();
			}
			if (current.bloomIntensity() > 0f) {
				lastBloomIntensity = current.bloomIntensity();
			}
			if (current.outlines()) {
				lastOutlineRgba = current.outlineRgba();
			}
			if (current.fog()) {
				lastFogDensity = current.fogDensity();
				lastFogRgba = current.fogRgba();
			}
			if (current.toon()) {
				lastToonBands = current.toonBands();
			}
			if (current.rim()) {
				lastRimIntensity = current.rimIntensity();
				lastRimRgba = current.rimRgba();
			}
			if (current.hasVignette()) {
				lastVignette = current.vignette();
			}
			if (current.dof()) {
				lastDofStrength = current.dofStrength();
			}
			if (current.hemisphere() && current.groundAmbientRgba() != 0) {
				lastGroundRgba = current.groundAmbientRgba();
			}

			final boolean mapOrder = surface.getData() != null && surface.getData().isMapOrder();
			GamaMenu.check(effectsMenu, "Shadows", current.shadows(), _ -> {
				final boolean next = !current.shadows();
				toggleEffect(IKeyword.SHADOWS, next, ov -> ov.withShadows(null), ov -> ov.withShadows(next));
			}, null);
			final String aoLabel = mapOrder
					? "Ambient Occlusion (SSAO) — disabled in map_order"
					: "Ambient Occlusion (SSAO)";
			final MenuItem aoItem = GamaMenu.check(effectsMenu, aoLabel, current.aoIntensity() > 0f && !mapOrder, _ -> {
				final boolean next = current.aoIntensity() <= 0f;
				final float nextAo = next ? (lastAoIntensity > 0f ? lastAoIntensity : DEFAULT_AO_INTENSITY) : 0f;
				toggleEffect(IKeyword.AO, next, ov -> ov.withAo(null), ov -> ov.withAo(nextAo));
			}, null);
			aoItem.setEnabled(!mapOrder);
			GamaMenu.check(effectsMenu, "Bloom / Glow", current.bloomIntensity() > 0f, _ -> {
				final boolean next = current.bloomIntensity() <= 0f;
				final float nextBloom = next ? (lastBloomIntensity > 0f ? lastBloomIntensity : DEFAULT_BLOOM_INTENSITY)
						: 0f;
				toggleEffect(IKeyword.BLOOM, next, ov -> ov.withBloom(null), ov -> ov.withBloom(nextBloom));
			}, null);
			final String oitLabel = mapOrder
					? "Order-Independent Transparency (WBOIT) — disabled in map_order"
					: "Order-Independent Transparency (WBOIT)";
			final MenuItem oitItem = GamaMenu.check(effectsMenu, oitLabel, current.oit() && !mapOrder, _ -> {
				final boolean next = !current.oit();
				toggleEffect(IKeyword.OIT, next, ov -> ov.withOit(null), ov -> ov.withOit(next));
			}, null);
			oitItem.setEnabled(!mapOrder);
			GamaMenu.check(effectsMenu, "Specular Highlights", current.specular(), _ -> {
				final boolean next = !current.specular();
				toggleEffect(IKeyword.SPECULAR, next, ov -> ov.withSpecular(null), ov -> ov.withSpecular(next));
			}, null);
			final String outlinesLabel = mapOrder ? "Outlines — disabled in map_order" : "Outlines";
			final MenuItem outlinesItem = GamaMenu.check(effectsMenu, outlinesLabel, current.outlines() && !mapOrder,
					_ -> {
						final boolean next = !current.outlines();
						final int nextOutline = next
								? (lastOutlineRgba != 0 ? lastOutlineRgba : EffectSettings.DEFAULT_OUTLINE_RGBA) : 0;
						toggleEffect(IKeyword.OUTLINES, next, ov -> ov.withOutlineRgba(null),
								ov -> ov.withOutlineRgba(nextOutline));
					}, null);
			outlinesItem.setEnabled(!mapOrder);
			final String fogLabel = mapOrder ? "Atmospheric Fog — disabled in map_order" : "Atmospheric Fog";
			final MenuItem fogItem = GamaMenu.check(effectsMenu, fogLabel, current.fog() && !mapOrder, _ -> {
				final boolean next = !current.fog();
				final float nextDensity = next ? (lastFogDensity > 0f ? lastFogDensity : DEFAULT_FOG_DENSITY) : 0f;
				final int nextRgba = next ? lastFogRgba : 0;
				toggleEffect(IKeyword.FOG, next, ov -> ov.withFog(null, null), ov -> ov.withFog(nextDensity, nextRgba));
			}, null);
			fogItem.setEnabled(!mapOrder);
			GamaMenu.check(effectsMenu, "HDR Tone Mapping (ACES)", current.tonemap(), _ -> {
				final boolean next = !current.tonemap();
				toggleEffect(IKeyword.TONEMAP, next, ov -> ov.withTonemap(null), ov -> ov.withTonemap(next));
			}, null);
			GamaMenu.check(effectsMenu, "Toon Shading", current.toon(), _ -> {
				final boolean next = !current.toon();
				final int nextBands = next ? (lastToonBands >= 2 ? lastToonBands : DEFAULT_TOON_BANDS) : 0;
				toggleEffect(IKeyword.TOON, next, ov -> ov.withToonBands(null), ov -> ov.withToonBands(nextBands));
			}, null);
			final String rimLabel = mapOrder ? "Rim Highlight — disabled in map_order" : "Rim Highlight";
			final MenuItem rimItem = GamaMenu.check(effectsMenu, rimLabel, current.rim() && !mapOrder, _ -> {
				final boolean next = !current.rim();
				final float nextRim = next ? (lastRimIntensity > 0f ? lastRimIntensity : DEFAULT_RIM_INTENSITY) : 0f;
				final int nextRgba = next ? lastRimRgba : 0;
				toggleEffect(IKeyword.RIM, next, ov -> ov.withRim(null, null), ov -> ov.withRim(nextRim, nextRgba));
			}, null);
			rimItem.setEnabled(!mapOrder);
			GamaMenu.check(effectsMenu, "Vignette", current.hasVignette(), _ -> {
				final boolean next = !current.hasVignette();
				final float nextVig = next ? (lastVignette > 0f ? lastVignette : DEFAULT_VIGNETTE) : 0f;
				toggleEffect(IKeyword.VIGNETTE, next, ov -> ov.withVignette(null), ov -> ov.withVignette(nextVig));
			}, null);

			GamaMenu.separate(effectsMenu);
			final String dofLabel = mapOrder
					? "Depth of Field (Camera) — disabled in map_order"
					: "Depth of Field (Camera)";
			final MenuItem dofItem = GamaMenu.check(effectsMenu, dofLabel, current.dof() && !mapOrder, _ -> {
				final boolean next = !current.dof();
				final float nextDof = next ? (lastDofStrength > 0f ? lastDofStrength : DEFAULT_DOF_STRENGTH) : 0f;
				toggleEffect(IKeyword.DOF, next, ov -> ov.withDof(null), ov -> ov.withDof(nextDof));
			}, null);
			dofItem.setEnabled(!mapOrder);
			GamaMenu.check(effectsMenu, "Hemisphere Ambient (Light)", current.hemisphere(), _ -> {
				final boolean next = !current.hemisphere();
				final int nextGround = lastGroundRgba != 0 ? lastGroundRgba : EffectSettings.DEFAULT_GROUND_AMBIENT_RGBA;
				toggleEffect(IKeyword.GROUND, next, ov -> ov.withHemisphere(null, null),
						ov -> ov.withHemisphere(next, nextGround));
			}, null);

			GamaMenu.separate(effectsMenu);
			GamaMenu.action(effectsMenu, "Reset to Display Defaults", _ -> {
				final GL4DisplaySurface s = getDisplaySurface();
				if (s == null || s.isDisposed()) return;
				lastAoIntensity = DEFAULT_AO_INTENSITY;
				lastBloomIntensity = DEFAULT_BLOOM_INTENSITY;
				lastOutlineRgba = EffectSettings.DEFAULT_OUTLINE_RGBA;
				lastFogDensity = DEFAULT_FOG_DENSITY;
				lastFogRgba = 0;
				lastToonBands = DEFAULT_TOON_BANDS;
				lastRimIntensity = DEFAULT_RIM_INTENSITY;
				lastRimRgba = 0;
				lastVignette = DEFAULT_VIGNETTE;
				lastDofStrength = DEFAULT_DOF_STRENGTH;
				lastGroundRgba = EffectSettings.DEFAULT_GROUND_AMBIENT_RGBA;
				s.resetEffectOverrides();
			});
			final Point loc;
			if (trigger.widget instanceof ToolItem item && !item.isDisposed()) {
				final Rectangle b = item.getBounds();
				loc = rightTb.toDisplay(b.x, b.y + b.height);
			} else {
				loc = rightTb.toDisplay(trigger.x, trigger.y);
			}
			effectsMenu.setLocation(loc);
			effectsMenu.setVisible(true);
		}, SWT.RIGHT);
	}

	private void disposeEffectsMenu() {
		if (effectsMenu != null && !effectsMenu.isDisposed()) {
			effectsMenu.dispose();
		}
		effectsMenu = null;
	}

	@Override
	public void widgetDisposed(final DisposeEvent e) {
		disposeEffectsMenu();
		super.widgetDisposed(e);
	}

	private void toggleEffect(final String effectKey, final boolean nextEnabled,
			final UnaryOperator<GL4Graphics.EffectOverrides> clearThisOverride,
			final UnaryOperator<GL4Graphics.EffectOverrides> applyOverride) {
		final GL4DisplaySurface surface = getDisplaySurface();
		if (surface == null || surface.isDisposed()) return;
		surface.toggleEffect(effectKey, nextEnabled, clearThisOverride, applyOverride);
	}

	@Override
	public boolean largePauseIcon() { return true; }

	@Override
	public void setFocus() {
		// Left empty intentionally so focusing the view does not steal interaction from NEWT/overlay controls.
	}
}
