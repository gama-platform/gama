/*******************************************************************************************************
 *
 * Chart3DViewState.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data interactive camera and toolbar state for a single 3D chart layer, updated live on the GL thread via
 * {@link ViewportCommand.UpdateChart3DView} so users can orbit, zoom, pan, and toggle view presets at 60+ FPS even
 * while the simulation is paused.
 */
public record Chart3DViewState(int layerId, float azimuthDeg, float elevationDeg, float distance, float panX,
		float panY, boolean ortho, boolean wireframe, boolean hovered, int hoveredButton) {

	/** Default isometric azimuth for 3D cube charts (degrees). */
	public static final float DEFAULT_AZIMUTH = 42f;
	/** Default isometric elevation for 3D cube charts (degrees). */
	public static final float DEFAULT_ELEVATION = 28f;
	/** Default camera distance from the {@code [-0.5..0.5]^3} chart cube center. */
	public static final float DEFAULT_DISTANCE = 2.65f;
	/** Default elevation for 3D pie charts (degrees). */
	public static final float DEFAULT_PIE_ELEVATION = 42f;

	/** Creates the default view state for a newly seen 3D chart layer. */
	public static Chart3DViewState defaultFor(final int layerId, final boolean isPie) {
		return new Chart3DViewState(layerId, isPie ? 0f : DEFAULT_AZIMUTH,
				isPie ? DEFAULT_PIE_ELEVATION : DEFAULT_ELEVATION, isPie ? 2.35f : DEFAULT_DISTANCE, 0f, 0f, false,
				false, false, -1);
	}
}
