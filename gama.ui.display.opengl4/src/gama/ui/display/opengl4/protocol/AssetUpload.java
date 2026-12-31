/*******************************************************************************************************
 *
 * AssetUpload.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data GPU resource upload or release command keyed by an integer {@code assetId}.
 */
public sealed interface AssetUpload
		permits AssetUpload.MeshAsset, AssetUpload.TextureAsset, AssetUpload.ReleaseAsset {

	/**
	 * Returns the identifier of the asset targeted by this command.
	 *
	 * @return the asset identifier
	 */
	int assetId();

	/**
	 * Single material sub-mesh within a {@link MeshAsset}.
	 *
	 * @param materialTextureAssetId
	 *            texture asset ID bound for this sub-mesh, or negative if untextured
	 * @param materialRgba
	 *            packed RGBA base color
	 * @param packedVertices24B
	 *            packed 24-byte-per-vertex buffer
	 * @param vertexCount
	 *            number of vertices in {@code packedVertices24B}
	 * @param indices
	 *            triangle index array
	 * @param indexCount
	 *            number of valid indices in {@code indices}
	 */
	record SubMesh(int materialTextureAssetId, int materialRgba, byte[] packedVertices24B, int vertexCount,
			int[] indices, int indexCount) {
	}

	/**
	 * Uploads or updates a static mesh asset.
	 *
	 * @param assetId
	 *            unique mesh asset ID
	 * @param revision
	 *            asset revision number
	 * @param subMeshes
	 *            constituent sub-meshes
	 */
	record MeshAsset(int assetId, long revision, SubMesh[] subMeshes) implements AssetUpload {
	}

	/**
	 * Uploads or updates a 2D texture asset from BGRA pixel data.
	 *
	 * @param assetId
	 *            unique texture asset ID
	 * @param revision
	 *            asset revision number
	 * @param width
	 *            texture width in pixels
	 * @param height
	 *            texture height in pixels
	 * @param bgraPixels
	 *            packed BGRA pixels ({@code width * height})
	 * @param smooth
	 *            whether linear filtering should be used
	 * @param repeating
	 *            whether texture coordinates wrap instead of clamping
	 * @param volatileTex
	 *            whether this texture is updated frequently (e.g. dynamic grid/image)
	 */
	record TextureAsset(int assetId, long revision, int width, int height, int[] bgraPixels, boolean smooth,
			boolean repeating, boolean volatileTex) implements AssetUpload {
	}

	/**
	 * Releases GPU resources associated with {@code assetId}.
	 *
	 * @param assetId
	 *            asset ID to release
	 */
	record ReleaseAsset(int assetId) implements AssetUpload {
	}
}
