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
 */
public record LayerDescriptor(int layerId, int order, boolean visible, boolean isStatic, boolean isScreen,
		boolean contentIsScreen, boolean selectable, boolean fading, int traceCapacity, float alpha, float offX,
		float offY, float offZ, float scaleX, float scaleY, float scaleZ, float rotAngleDeg, float rotAxisX,
		float rotAxisY, float rotAxisZ, int screenX, int screenY, int screenW, int screenH, int bgRgba, int borderRgba,
		boolean rounded, long revision) {

	/** Reserved layer ID for the world environment frame. */
	public static final int ID_WORLD_FRAME = -2;

	/** Reserved layer ID for the world coordinate axes. */
	public static final int ID_WORLD_AXES = -1;

	/** Reserved layer ID for the HUD / FPS overlay. */
	public static final int ID_HUD = -3;
}
