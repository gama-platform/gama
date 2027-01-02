/*******************************************************************************************************
 *
 * LayerDescriptor.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data descriptor for a single display layer's layout, transform, and lifetime flags.
 *
 * @param layerId
 *            unique layer identifier (non-negative for model layers, negative for reserved system layers)
 * @param order
 *            rendering order index
 * @param visible
 *            whether the layer is visible
 * @param isStatic
 *            whether the layer is static (retains cached packets across frames unless re-uploaded)
 * @param isScreen
 *            whether the layer itself is positioned in screen space
 * @param contentIsScreen
 *            whether geometry inside the layer uses screen-space coordinates
 * @param selectable
 *            whether geometries in this layer participate in picking
 * @param fading
 *            whether trace fading is active
 * @param traceCapacity
 *            maximum trace slice history capacity (0 when tracing is disabled)
 * @param alpha
 *            layer opacity in {@code [0, 1]}
 * @param offX
 *            layer translation offset X
 * @param offY
 *            layer translation offset Y
 * @param offZ
 *            layer translation offset Z
 * @param scaleX
 *            layer scale X
 * @param scaleY
 *            layer scale Y
 * @param scaleZ
 *            layer scale Z
 * @param rotAngleDeg
 *            layer rotation angle in degrees
 * @param rotAxisX
 *            layer rotation axis X
 * @param rotAxisY
 *            layer rotation axis Y
 * @param rotAxisZ
 *            layer rotation axis Z
 * @param screenX
 *            overlay/screen region X
 * @param screenY
 *            overlay/screen region Y
 * @param screenW
 *            overlay/screen region width
 * @param screenH
 *            overlay/screen region height
 * @param bgRgba
 *            overlay background RGBA
 * @param borderRgba
 *            overlay border RGBA
 * @param rounded
 *            whether overlay corners are rounded
 * @param revision
 *            layer content revision number
 * @param pipCamera
 *            optional secondary 3D camera rendered as a live picture-in-picture view inside this screen overlay
 * @param pipExposure
 *            HDR exposure multiplier of {@code pipCamera}
 * @param pipDof
 *            depth-of-field blur strength of {@code pipCamera}
 * @param showCornerAnchors
 *            whether interactive 4-corner resize anchors should be rendered on top of this screen layer
 * @param activeCorner
 *            highlighted corner index ({@code 0}=TL, {@code 1}=TR, {@code 2}=BR, {@code 3}=BL) or {@code -1}
 */
public record LayerDescriptor(int layerId, int order, boolean visible, boolean isStatic, boolean isScreen,
		boolean contentIsScreen, boolean selectable, boolean fading, int traceCapacity, float alpha, float offX,
		float offY, float offZ, float scaleX, float scaleY, float scaleZ, float rotAngleDeg, float rotAxisX,
		float rotAxisY, float rotAxisZ, int screenX, int screenY, int screenW, int screenH, int bgRgba, int borderRgba,
		boolean rounded, long revision, CameraState pipCamera, float pipExposure, float pipDof,
		boolean showCornerAnchors, int activeCorner) {

	public LayerDescriptor(final int layerId, final int order, final boolean visible, final boolean isStatic,
			final boolean isScreen, final boolean contentIsScreen, final boolean selectable, final boolean fading,
			final int traceCapacity, final float alpha, final float offX, final float offY, final float offZ,
			final float scaleX, final float scaleY, final float scaleZ, final float rotAngleDeg, final float rotAxisX,
			final float rotAxisY, final float rotAxisZ, final int screenX, final int screenY, final int screenW,
			final int screenH, final int bgRgba, final int borderRgba, final boolean rounded, final long revision,
			final CameraState pipCamera, final float pipExposure, final float pipDof) {
		this(layerId, order, visible, isStatic, isScreen, contentIsScreen, selectable, fading, traceCapacity, alpha,
				offX, offY, offZ, scaleX, scaleY, scaleZ, rotAngleDeg, rotAxisX, rotAxisY, rotAxisZ, screenX, screenY,
				screenW, screenH, bgRgba, borderRgba, rounded, revision, pipCamera, pipExposure, pipDof, false, -1);
	}

	public LayerDescriptor(final int layerId, final int order, final boolean visible, final boolean isStatic,
			final boolean isScreen, final boolean contentIsScreen, final boolean selectable, final boolean fading,
			final int traceCapacity, final float alpha, final float offX, final float offY, final float offZ,
			final float scaleX, final float scaleY, final float scaleZ, final float rotAngleDeg, final float rotAxisX,
			final float rotAxisY, final float rotAxisZ, final int screenX, final int screenY, final int screenW,
			final int screenH, final int bgRgba, final int borderRgba, final boolean rounded, final long revision) {
		this(layerId, order, visible, isStatic, isScreen, contentIsScreen, selectable, fading, traceCapacity, alpha,
				offX, offY, offZ, scaleX, scaleY, scaleZ, rotAngleDeg, rotAxisX, rotAxisY, rotAxisZ, screenX, screenY,
				screenW, screenH, bgRgba, borderRgba, rounded, revision, null, 1f, 0f, false, -1);
	}

	/** Reserved layer ID for the world environment frame. */
	public static final int ID_WORLD_FRAME = -2;

	/** Reserved layer ID for the world coordinate axes. */
	public static final int ID_WORLD_AXES = -1;

	/** Reserved layer ID for the HUD / FPS overlay. */
	public static final int ID_HUD = -3;
}
