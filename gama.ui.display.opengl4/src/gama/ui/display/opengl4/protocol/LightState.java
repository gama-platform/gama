/*******************************************************************************************************
 *
 * LightState.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data description of a scene light source.
 *
 * @param kind
 *            one of {@link #KIND_DIRECTIONAL}, {@link #KIND_POINT}, {@link #KIND_SPOT}, or {@link #KIND_AMBIENT}
 * @param px
 *            light position X in world coordinates
 * @param py
 *            light position Y in world coordinates
 * @param pz
 *            light position Z in world coordinates
 * @param dx
 *            light direction X (normalized or raw)
 * @param dy
 *            light direction Y
 * @param dz
 *            light direction Z
 * @param r
 *            red intensity
 * @param g
 *            green intensity
 * @param b
 *            blue intensity
 * @param attenConst
 *            constant attenuation term
 * @param attenLin
 *            linear attenuation term
 * @param attenQuad
 *            quadratic attenuation term
 * @param spotCutoffCos
 *            cosine of the spot cone half-angle
 * @param castShadow
 *            whether this light casts shadows
 * @param shadowBias
 *            depth bias used during shadow sampling
 * @param drawHelper
 *            whether to render a debug light helper gizmo
 */
public record LightState(int kind, float px, float py, float pz, float dx, float dy, float dz, float r, float g, float b,
		float attenConst, float attenLin, float attenQuad, float spotCutoffCos, boolean castShadow, float shadowBias,
		boolean drawHelper) {

	/** Directional (infinite) light kind. */
	public static final int KIND_DIRECTIONAL = 0;

	/** Omnidirectional point light kind. */
	public static final int KIND_POINT = 1;

	/** Conical spotlight kind. */
	public static final int KIND_SPOT = 2;

	/** Ambient-only light kind. */
	public static final int KIND_AMBIENT = 3;
}
