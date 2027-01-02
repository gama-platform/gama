/*******************************************************************************************************
 *
 * MeshSceneData.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.file;

import java.awt.image.BufferedImage;

import gama.api.runtime.scope.IScope;

/**
 * Format-agnostic, zero-OpenGL 3D mesh, material, node-hierarchy, and animation representation shared across 3D asset
 * loaders ({@link GamaObjFile}, {@code GamaGltfFile}) and GPU display producers.
 *
 * @param parts
 *            rest-pose mesh parts (one for static merged assets, or multiple for rigid-animated node hierarchies)
 * @param rigidAnimator
 *            optional thread-safe evaluator returning column-major 4x4 part transforms in normalized asset space at
 *            {@code timeSeconds}, or {@code null} when not rigid-animated
 * @param bakedPoseFrames
 *            optional pre-sampled loop of deformed {@code [frameIndex][partIndex]} mesh parts for skinned or
 *            morph-target animations, or {@code null} when not vertex-animated
 * @param clipDurationSeconds
 *            duration in seconds of the default animation loop ({@code <= 0} when static)
 * @param hasMaterials
 *            whether the source file defines explicit surface colors or textures (preventing fallback to default agent
 *            core color when {@code draw} omits {@code color:})
 */
public record MeshSceneData(NodePart[] parts, RigidTransformEvaluator rigidAnimator, NodePart[][] bakedPoseFrames,
		double clipDurationSeconds, boolean hasMaterials) {

	/** Immutable column-major 4x4 identity matrix. */
	public static final float[] IDENTITY_MAT4 =
			{ 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f };

	/**
	 * Surface material properties for a single sub-mesh slice.
	 *
	 * @param r
	 *            base diffuse red factor in {@code [0, 1]}
	 * @param g
	 *            base diffuse green factor in {@code [0, 1]}
	 * @param b
	 *            base diffuse blue factor in {@code [0, 1]}
	 * @param a
	 *            base opacity factor in {@code [0, 1]}
	 * @param emissiveR
	 *            emissive red factor in {@code [0, 1]}
	 * @param emissiveG
	 *            emissive green factor in {@code [0, 1]}
	 * @param emissiveB
	 *            emissive blue factor in {@code [0, 1]}
	 * @param embeddedTexture
	 *            decoded embedded texture image (e.g. from a {@code .glb} binary chunk or {@code data:} URI), or
	 *            {@code null}
	 * @param externalTexturePath
	 *            resolved absolute path to an external texture image file on disk, or {@code null}
	 * @param textureCacheId
	 *            stable unique identifier used by GPU registries to cache {@code embeddedTexture} or
	 *            {@code externalTexturePath} across frames, or {@code null} when untextured
	 */
	public record MaterialSlice(float r, float g, float b, float a, float emissiveR, float emissiveG, float emissiveB,
			BufferedImage embeddedTexture, String externalTexturePath, String textureCacheId, boolean alphaBlend) {

		public MaterialSlice(final float r, final float g, final float b, final float a, final float emissiveR,
				final float emissiveG, final float emissiveB, final BufferedImage embeddedTexture,
				final String externalTexturePath, final String textureCacheId) {
			this(r, g, b, a, emissiveR, emissiveG, emissiveB, embeddedTexture, externalTexturePath, textureCacheId,
					a < 0.995f);
		}

		/** Default untextured opaque white material slice. */
		public static final MaterialSlice DEFAULT_WHITE =
				new MaterialSlice(1f, 1f, 1f, 1f, 0f, 0f, 0f, null, null, null, false);
	}

	/**
	 * Indexed triangle sub-mesh sharing a single {@link MaterialSlice}.
	 *
	 * @param material
	 *            surface material descriptor
	 * @param positions
	 *            packed {@code x, y, z} vertex positions ({@code 3 * vertexCount})
	 * @param normals
	 *            packed {@code nx, ny, nz} unit vertex normals ({@code 3 * vertexCount})
	 * @param uvs
	 *            optional packed {@code u, v} top-down texture coordinates ({@code 2 * vertexCount}), or {@code null}
	 * @param colorsRgba
	 *            optional packed {@code RGBA8} per-vertex colors ({@code vertexCount}), or {@code null} for white
	 * @param indices
	 *            triangle vertex indices ({@code 3 * triangleCount})
	 */
	public record PrimitiveSlice(MaterialSlice material, float[] positions, float[] normals, float[] uvs,
			int[] colorsRgba, int[] indices) {

		/** Returns the number of vertices stored in {@link #positions()}. */
		public int vertexCount() {
			return positions == null ? 0 : positions.length / 3;
		}
	}

	/**
	 * Group of {@link PrimitiveSlice}s sharing one local-to-asset affine transform.
	 *
	 * @param primitives
	 *            constituent material sub-meshes
	 * @param restTransformColMajor16
	 *            column-major 4x4 transform mapping node-local coordinates into normalized asset space
	 */
	public record NodePart(PrimitiveSlice[] primitives, float[] restTransformColMajor16) {
	}

	/**
	 * Thread-safe evaluator computing per-part column-major 4x4 transforms in normalized asset space at playback time
	 * {@code timeSeconds}.
	 */
	@FunctionalInterface
	public interface RigidTransformEvaluator {

		/**
		 * Evaluates column-major 4x4 transforms for every {@link NodePart} in {@link MeshSceneData#parts()} at
		 * {@code timeSeconds}.
		 */
		float[][] evaluatePartTransforms(double timeSeconds);
	}

	/**
	 * Implemented by 3D file assets capable of supplying structured GPU-ready {@link MeshSceneData} without converting
	 * through JTS polygons.
	 */
	public interface I3DAssetProvider {

		/** Decodes and caches the 3D scene representation for this asset. */
		MeshSceneData getMeshSceneData(IScope scope);

		/** Monotonic revision counter incremented whenever underlying file contents are invalidated. */
		long getContentsRevision();
	}
}
