/*******************************************************************************************************
 *
 * EffectSettings.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Immutable post-processing and lighting effect settings for a single rendered frame.
 *
 * @param shadows
 *            whether shadow mapping is enabled
 * @param aoIntensity
 *            ambient occlusion intensity (0 disables AO)
 * @param bloomIntensity
 *            bloom intensity (0 disables bloom)
 * @param oit
 *            whether order-independent transparency is enabled
 * @param specular
 *            whether specular highlights are enabled
 * @param shadowResolution
 *            shadow map resolution in texels per side
 */
public record EffectSettings(boolean shadows, float aoIntensity, float bloomIntensity, boolean oit, boolean specular,
		int shadowResolution) {

	/** Default effect settings with all expensive effects disabled and a 2048px shadow map. */
	public static final EffectSettings DEFAULT = new EffectSettings(false, 0f, 0f, false, false, 2048);
}
