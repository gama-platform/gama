/*******************************************************************************************************
 *
 * PickResult.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data result of a GPU color/depth picking request.
 *
 * @param layerId
 *            picked layer ID, or {@link #LAYER_NONE} when nothing was hit
 * @param localPickId
 *            layer-local pick ID, {@link #PICK_WORLD} when the world background/ground was hit, or {@link #PICK_NONE}
 * @param worldX
 *            picked world X coordinate
 * @param worldY
 *            picked world Y coordinate
 * @param worldZ
 *            picked world Z coordinate
 * @param hit
 *            whether an object or world surface was hit
 */
public record PickResult(int layerId, int localPickId, float worldX, float worldY, float worldZ, boolean hit) {

	/** Sentinel layer ID indicating no layer was picked. */
	public static final int LAYER_NONE = Integer.MIN_VALUE;

	/** Sentinel pick ID indicating the world background/ground plane was picked. */
	public static final int PICK_WORLD = -1;

	/** Sentinel pick ID indicating nothing was picked. */
	public static final int PICK_NONE = 0;
}
