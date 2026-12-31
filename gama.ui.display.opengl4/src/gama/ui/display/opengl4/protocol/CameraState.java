/*******************************************************************************************************
 *
 * CameraState.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data camera configuration sent from the producer or surface to the GPU engine.
 *
 * @param eyeX
 *            camera eye X in world space
 * @param eyeY
 *            camera eye Y in world space
 * @param eyeZ
 *            camera eye Z in world space
 * @param targetX
 *            look-at target X in world space
 * @param targetY
 *            look-at target Y in world space
 * @param targetZ
 *            look-at target Z in world space
 * @param upX
 *            camera up vector X
 * @param upY
 *            camera up vector Y
 * @param upZ
 *            camera up vector Z
 * @param fovDeg
 *            vertical field of view in degrees (perspective mode)
 * @param zNear
 *            near clip plane distance
 * @param zFar
 *            far clip plane distance
 * @param ortho
 *            whether orthographic projection is active
 * @param orthoZoom
 *            orthographic zoom scale
 * @param resizeScaleFactor
 *            viewport resize scale factor applied to orthographic framing
 * @param hasModelRotation
 *            whether an extra model rotation around {@code rotCenter} is applied
 * @param rotAngleDeg
 *            model rotation angle in degrees
 * @param rotAxisX
 *            model rotation axis X
 * @param rotAxisY
 *            model rotation axis Y
 * @param rotAxisZ
 *            model rotation axis Z
 * @param rotCenterX
 *            model rotation pivot X
 * @param rotCenterY
 *            model rotation pivot Y
 * @param rotCenterZ
 *            model rotation pivot Z
 */
public record CameraState(float eyeX, float eyeY, float eyeZ, float targetX, float targetY, float targetZ, float upX,
		float upY, float upZ, float fovDeg, float zNear, float zFar, boolean ortho, float orthoZoom,
		float resizeScaleFactor, boolean hasModelRotation, float rotAngleDeg, float rotAxisX, float rotAxisY,
		float rotAxisZ, float rotCenterX, float rotCenterY, float rotCenterZ) {
}
