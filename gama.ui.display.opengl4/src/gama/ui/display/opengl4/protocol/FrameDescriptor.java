/*******************************************************************************************************
 *
 * FrameDescriptor.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data per-frame global rendering state.
 *
 * @param bgRgba
 *            clear color packed as RGBA
 * @param ambientR
 *            global ambient light red component
 * @param ambientG
 *            global ambient light green component
 * @param ambientB
 *            global ambient light blue component
 * @param worldWidth
 *            simulation environment width in world units
 * @param worldHeight
 *            simulation environment height in world units
 * @param maxEnvDim
 *            maximum environment dimension
 * @param lightingEnabled
 *            whether scene lighting is enabled
 * @param wireframe
 *            whether global wireframe mode is active
 * @param mapOrder
 *            whether map-order depth sorting is active
 * @param ortho
 *            whether orthographic projection is active
 * @param antialias
 *            whether antialiasing is enabled
 * @param showFps
 *            whether the FPS overlay is shown
 * @param drawEnv
 *            whether the world frame/environment bounds should be drawn
 * @param zFactor
 *            vertical Z exaggeration factor
 * @param zFightingEnabled
 *            whether Z-fighting mitigation offset is active
 * @param lights
 *            active scene lights
 * @param effects
 *            post-processing and shadow settings
 * @param keystoneActive
 *            whether keystone warping is active
 * @param keystoneCorners8
 *            eight normalized keystone corner coordinates {@code [x0,y0, x1,y1, x2,y2, x3,y3]}
 * @param drawRoi
 *            whether the region-of-interest box is drawn
 * @param roiMinX
 *            ROI minimum X
 * @param roiMinY
 *            ROI minimum Y
 * @param roiMaxX
 *            ROI maximum X
 * @param roiMaxY
 *            ROI maximum Y
 * @param roiMaxZ
 *            ROI maximum Z
 * @param drawRotationHelper
 *            whether the rotation pivot helper is drawn
 * @param rotHelperX
 *            rotation helper X
 * @param rotHelperY
 *            rotation helper Y
 * @param rotHelperZ
 *            rotation helper Z
 * @param rotHelperRadius
 *            rotation helper radius
 */
public record FrameDescriptor(int bgRgba, float ambientR, float ambientG, float ambientB, float worldWidth,
		float worldHeight, float maxEnvDim, boolean lightingEnabled, boolean wireframe, boolean mapOrder,
		boolean ortho, boolean antialias, boolean showFps, boolean drawEnv, float zFactor, boolean zFightingEnabled,
		LightState[] lights, EffectSettings effects, boolean keystoneActive, float[] keystoneCorners8, boolean drawRoi,
		float roiMinX, float roiMinY, float roiMaxX, float roiMaxY, float roiMaxZ, boolean drawRotationHelper,
		float rotHelperX, float rotHelperY, float rotHelperZ, float rotHelperRadius) {
}
