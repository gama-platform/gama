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
 * Immutable post-processing, camera-optics, hemisphere-ambient, and lighting effect settings for a single rendered
 * frame.
 *
 * @param shadows
 *            whether shadow mapping (plus automatic screen-space contact shadows) is enabled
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
 * @param outlineRgba
 *            packed RGBA8 screen-space outline color ({@code 0} or alpha {@code 0} disables outlines)
 * @param outlineWidthPx
 *            screen-space outline width in logical pixels (sourced from {@code pref_display_line_width})
 * @param fogDensity
 *            atmospheric depth fog density ({@code 0} disables fog)
 * @param fogRgba
 *            packed RGBA8 custom fog color ({@code 0} inherits the display background color)
 * @param tonemap
 *            whether ACES filmic HDR tone mapping is enabled
 * @param toonBands
 *            cel/toon shading quantization band count ({@code 0} disables toon shading; active values are 2..8)
 * @param rimIntensity
 *            Fresnel rim highlight intensity ({@code 0} disables rim highlighting)
 * @param rimRgba
 *            packed RGBA8 rim highlight color ({@code 0} defaults to white)
 * @param vignette
 *            viewport vignette darkening strength ({@code 0} disables vignette)
 * @param exposure
 *            camera HDR exposure multiplier (default {@code 1.0})
 * @param dofStrength
 *            camera depth-of-field blur strength ({@code 0} disables DoF)
 * @param hemisphere
 *            whether {@code #ambient} hemisphere sky/ground lighting is active
 * @param groundAmbientRgba
 *            packed RGBA8 ground-bounce color used when {@code hemisphere} is active
 */
public record EffectSettings(boolean shadows, float aoIntensity, float bloomIntensity, boolean oit,
		float specularIntensity, int shadowResolution, int outlineRgba, float outlineWidthPx, float fogDensity,
		int fogRgba, boolean tonemap, int toonBands, float rimIntensity, int rimRgba, float vignette, float exposure,
		float dofStrength, boolean hemisphere, int groundAmbientRgba) {

	/** Default dark charcoal outline color (little-endian RGBA8: {@code rgb(30, 34, 42, 220)}). */
	public static final int DEFAULT_OUTLINE_RGBA = 30 | (34 << 8) | (42 << 16) | (220 << 24);

	/** Default pure white rim highlight color (little-endian RGBA8: {@code rgb(255, 255, 255, 255)}). */
	public static final int DEFAULT_RIM_RGBA = 0xFFFFFFFF;

	/** Default warm-earth ground bounce color for hemisphere ambient lighting ({@code rgb(135, 118, 98, 255)}). */
	public static final int DEFAULT_GROUND_AMBIENT_RGBA = 135 | (118 << 8) | (98 << 16) | (255 << 24);

	/** Default effect settings with all optional effects disabled, exposure 1.0, and a 2048px shadow map. */
	public static final EffectSettings DEFAULT = new EffectSettings(false, 0f, 0f, false, 0f, 2048, 0, 1f, 0f, 0,
			false, 0, 0f, 0, 0f, 1f, 0f, false, DEFAULT_GROUND_AMBIENT_RGBA);

	/** Returns {@code true} when specular highlights are enabled with non-zero intensity. */
	public boolean specular() {
		return specularIntensity > 0f;
	}

	/** Returns {@code true} when screen-space architectural outlines are enabled with non-zero alpha. */
	public boolean outlines() {
		return ((outlineRgba >>> 24) & 0xFF) > 0;
	}

	/** Returns {@code true} when atmospheric depth fog is active. */
	public boolean fog() {
		return fogDensity > 0f;
	}

	/** Returns {@code true} when cel/toon shading is active. */
	public boolean toon() {
		return toonBands >= 2;
	}

	/** Returns {@code true} when Fresnel rim highlighting is active. */
	public boolean rim() {
		return rimIntensity > 0f;
	}

	/** Returns {@code true} when viewport vignette is active. */
	public boolean hasVignette() {
		return vignette > 0f;
	}

	/** Returns {@code true} when camera depth of field is active. */
	public boolean dof() {
		return dofStrength > 0f;
	}

	public EffectSettings withShadows(final boolean value) {
		return new EffectSettings(value, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withAoIntensity(final float value) {
		return new EffectSettings(shadows, value, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withBloomIntensity(final float value) {
		return new EffectSettings(shadows, aoIntensity, value, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withOit(final boolean value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, value, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withSpecular(final boolean value) {
		return withSpecularIntensity(value ? 1f : 0f);
	}

	public EffectSettings withSpecularIntensity(final float value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, Math.clamp(value, 0f, 4f), shadowResolution,
				outlineRgba, outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette,
				exposure, dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withOutlineRgba(final int rgba) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, rgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withOutlineWidthPx(final float widthPx) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				widthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withFog(final float density, final int rgba) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, density, rgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withTonemap(final boolean value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, value, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withToonBands(final int bands) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, bands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withRim(final float intensity, final int rgba) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, intensity, rgba, vignette, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withVignette(final float value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, value, exposure,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withExposure(final float value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, value,
				dofStrength, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withDofStrength(final float value) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				value, hemisphere, groundAmbientRgba);
	}

	public EffectSettings withHemisphere(final boolean enabled, final int groundRgba) {
		return new EffectSettings(shadows, aoIntensity, bloomIntensity, oit, specularIntensity, shadowResolution, outlineRgba,
				outlineWidthPx, fogDensity, fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure,
				dofStrength, enabled, groundRgba);
	}
}
