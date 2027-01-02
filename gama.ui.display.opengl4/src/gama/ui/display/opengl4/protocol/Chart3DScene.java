/*******************************************************************************************************
 *
 * Chart3DScene.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Immutable pure-data 3D chart payload attached to a {@link LayerPacket}, rendered inside its own depth-tested
 * sub-viewport by {@code Chart3DPass}.
 *
 * <p>
 * All 3D chart coordinates live in normalized chart cube space {@code [-0.5 .. +0.5]^3} (X right, Y depth, Z up).
 * Solid vertices are packed at 28 bytes/vertex ({@code float x, y, z, nx, ny, nz; int rgba}); line vertices are packed
 * at 16 bytes/vertex ({@code float x, y, z; int rgba}).
 * </p>
 */
public record Chart3DScene(float plotX, float plotY, float plotW, float plotH, int bgRgba, int axisRgba, int gridRgba,
		int textRgba, boolean showBox, boolean showGrid, boolean isPie, String xTitle, String yTitle, String zTitle,
		float[] xTickPos, String[] xTickLabels, float[] yTickPos, String[] yTickLabels, float[] zTickPos,
		String[] zTickLabels, byte[] solidVerts28B, int solidVertCount, int[] solidIndices, int solidIndexCount,
		byte[] lineVerts16B, int lineVertCount, float[] pickCenters4, String[] pickLabels) {

	/** Stride in bytes of one packed lit 3D vertex ({@code pos3 + normal3 + rgba1}). */
	public static final int SOLID_VERTEX_STRIDE = 28;

	/** Stride in bytes of one packed unlit 3D line vertex ({@code pos3 + rgba1}). */
	public static final int LINE_VERTEX_STRIDE = 16;

	public boolean isEmpty() {
		return solidIndexCount <= 0 && lineVertCount <= 0 && !showBox;
	}
}
