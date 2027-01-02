/*******************************************************************************************************
 *
 * GltfLoader.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.file;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Pure-Java Khronos glTF 2.0 ({@code .glb} binary and {@code .gltf} JSON) decoder producing {@link MeshSceneData} and
 * normalized 3D bounding bounds with zero native or external 3D library dependencies.
 *
 * <p>
 * Converts glTF's right-handed Y-up coordinate frame ({@code +X right, +Y up, +Z forward}) into GAMA's Z-up asset
 * frame ({@code +X right, -Z_gltf -> +Y_gl, +Y_gltf -> +Z_up}) via a proper {@code +90°} rotation around {@code +X}
 * ({@code det = +1}, preserving triangle winding and normals). Scene normalization is applied as a single root
 * transform {@code rootNormalizeMatrix * nodeWorldMatrix(t)} so local node pivots (such as spinning vehicle wheel axles
 * or swinging door hinges) remain invariant during rigid animations.
 * </p>
 */
final class GltfLoader {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final int GLB_MAGIC = 0x46546C67; // "glTF"
	private static final int CHUNK_JSON = 0x4E4F534A; // "JSON"
	private static final int CHUNK_BIN = 0x004E4942; // "BIN\0"

	private static final int COMP_BYTE = 5120;
	private static final int COMP_UBYTE = 5121;
	private static final int COMP_SHORT = 5122;
	private static final int COMP_USHORT = 5123;
	private static final int COMP_UINT = 5125;
	private static final int COMP_FLOAT = 5126;

	private static final int MODE_TRIANGLES = 4;
	private static final int MODE_TRIANGLE_STRIP = 5;
	private static final int MODE_TRIANGLE_FAN = 6;

	private static final int MIN_BAKED_FRAMES = 8;
	private static final int MAX_BAKED_FRAMES = 36;
	private static final double BAKED_FPS = 15.0;

	/** Proper +90 deg rotation around +X mapping glTF Y-up (x, y, z) -> GAMA/GL Z-up (x, -z, y), column-major. */
	private static final float[] YUP_TO_ZUP = {
			1f, 0f, 0f, 0f,
			0f, 0f, 1f, 0f,
			0f, -1f, 0f, 0f,
			0f, 0f, 0f, 1f
	};

	record LoadedGltf(MeshSceneData scene, double minX, double maxX, double minY, double maxY, double minZ,
			double maxZ) {}

	private record RawPrimitive(MeshSceneData.MaterialSlice material, float[] positions, float[] normals, float[] uvs,
			int[] colorsRgba, int[] indices, int[] joints4, float[] weights4, float[][] morphPosDeltas,
			float[][] morphNormDeltas) {}

	private static final class NodeDef {
		int parent = -1;
		int[] children = new int[0];
		int meshIndex = -1;
		int skinIndex = -1;
		float[] explicitMatrix; // non-null if node specified "matrix" without TRS animation
		final float[] baseTranslation = { 0f, 0f, 0f };
		final float[] baseRotation = { 0f, 0f, 0f, 1f }; // x, y, z, w
		final float[] baseScale = { 1f, 1f, 1f };
		float[] baseWeights = new float[0];
	}

	private record SkinDef(int[] joints, float[][] inverseBindMatrices) {}

	private enum Interp {
		STEP, LINEAR, CUBICSPLINE
	}

	private enum TargetPath {
		TRANSLATION, ROTATION, SCALE, WEIGHTS
	}

	private record AnimChannel(int nodeIndex, TargetPath path, Interp interp, float[] inputTimes, float[] outputValues,
			int valueStride) {}

	private record MeshInstanceRef(int nodeIndex, int meshIndex, int skinIndex) {}

	private GltfLoader() {}

	static LoadedGltf load(final File file, final boolean centered) throws IOException {
		final byte[] fileBytes = Files.readAllBytes(file.toPath());
		final File parentDir = file.getParentFile();
		final String sourceId = file.getAbsolutePath();

		final JsonNode root;
		byte[] binChunk = null;

		if (fileBytes.length >= 12
				&& ByteBuffer.wrap(fileBytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() == GLB_MAGIC) {
			final ByteBuffer header = ByteBuffer.wrap(fileBytes).order(ByteOrder.LITTLE_ENDIAN);
			header.getInt(); // magic
			final int version = header.getInt();
			if (version != 2) throw new IOException("Unsupported GLB version: " + version + " in " + file);
			final int declaredLength = Math.min(header.getInt(), fileBytes.length);
			JsonNode parsedJson = null;
			int offset = 12;
			while (offset <= declaredLength - 8) {
				final int chunkLen = header.getInt(offset);
				final int chunkType = header.getInt(offset + 4);
				offset += 8;
				if (chunkLen < 0 || chunkLen > declaredLength - offset) {
					throw new IOException("Invalid or truncated GLB chunk in " + file);
				}
				if (chunkType == CHUNK_JSON && parsedJson == null) {
					parsedJson = MAPPER.readTree(new String(fileBytes, offset, chunkLen, StandardCharsets.UTF_8));
				} else if (chunkType == CHUNK_BIN && binChunk == null) {
					binChunk = Arrays.copyOfRange(fileBytes, offset, offset + chunkLen);
				}
				offset += chunkLen;
			}
			if (parsedJson == null) throw new IOException("Missing JSON chunk in GLB file: " + file);
			root = parsedJson;
		} else {
			root = MAPPER.readTree(fileBytes);
		}

		final byte[][] buffers = decodeBuffers(root.get("buffers"), binChunk, parentDir);
		final MaterialBuildResult matResult = decodeMaterials(root, buffers, parentDir, sourceId);
		final RawPrimitive[][] meshes = decodeMeshes(root, buffers, matResult.materials);
		final float[][] meshDefaultWeights = decodeMeshDefaultWeights(root);
		final NodeDef[] nodes = decodeNodes(root, meshDefaultWeights);
		final SkinDef[] skins = decodeSkins(root, buffers);
		final List<AnimChannel> channels = decodeFirstAnimation(root, buffers);

		// Determine root scene nodes
		final int[] sceneRoots = resolveSceneRootNodes(root, nodes);

		// Collect all mesh-bearing nodes reachable from the active scene roots
		final List<MeshInstanceRef> meshInstances = new ArrayList<>();
		for (final int rootNode : sceneRoots) {
			collectMeshInstances(rootNode, nodes, meshes.length, meshInstances);
		}

		if (meshInstances.isEmpty()) {
			final MeshSceneData empty = new MeshSceneData(new MeshSceneData.NodePart[0], null, null, 0d, false);
			return new LoadedGltf(empty, 0, 0, 0, 0, 0, 0);
		}

		// Compute rest-pose world matrices in glTF Y-up space, then convert to GAMA Z-up to find rest AABB
		final float[][] restWorldGltf = evaluateAllNodeWorldMatrices(nodes, sceneRoots, List.of(), 0.0, null);
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		boolean hasAnyVertex = false;

		for (final MeshInstanceRef ref : meshInstances) {
			final float[] zupNodeMat = mulMat4(YUP_TO_ZUP, restWorldGltf[ref.nodeIndex]);
			for (final RawPrimitive prim : meshes[ref.meshIndex]) {
				final float[] pos = prim.positions;
				for (int i = 0; i + 2 < pos.length; i += 3) {
					final float x = pos[i], y = pos[i + 1], z = pos[i + 2];
					final float wx = zupNodeMat[0] * x + zupNodeMat[4] * y + zupNodeMat[8] * z + zupNodeMat[12];
					final float wy = zupNodeMat[1] * x + zupNodeMat[5] * y + zupNodeMat[9] * z + zupNodeMat[13];
					final float wz = zupNodeMat[2] * x + zupNodeMat[6] * y + zupNodeMat[10] * z + zupNodeMat[14];
					if (wx < minX) minX = wx;
					if (wx > maxX) maxX = wx;
					if (wy < minY) minY = wy;
					if (wy > maxY) maxY = wy;
					if (wz < minZ) minZ = wz;
					if (wz > maxZ) maxZ = wz;
					hasAnyVertex = true;
				}
			}
		}

		if (!hasAnyVertex) {
			minX = maxX = minY = maxY = minZ = maxZ = 0d;
		}

		final float shiftX = (float) (-(minX + maxX) * 0.5d);
		final float shiftY = (float) (-(minY + maxY) * 0.5d);
		final float shiftZ = centered ? (float) (-(minZ + maxZ) * 0.5d) : (float) (-minZ);

		final double normMinX = minX + shiftX, normMaxX = maxX + shiftX;
		final double normMinY = minY + shiftY, normMaxY = maxY + shiftY;
		final double normMinZ = minZ + shiftZ, normMaxZ = maxZ + shiftZ;

		final float[] translateNorm = {
				1f, 0f, 0f, 0f,
				0f, 1f, 0f, 0f,
				0f, 0f, 1f, 0f,
				shiftX, shiftY, shiftZ, 1f
		};
		final float[] rootNormalizeMatrix = mulMat4(translateNorm, YUP_TO_ZUP);

		double clipDuration = 0d;
		boolean hasWeightAnim = false;
		for (final AnimChannel ch : channels) {
			if (ch.inputTimes.length > 0) {
				clipDuration = Math.max(clipDuration, ch.inputTimes[ch.inputTimes.length - 1]);
			}
			if (ch.path == TargetPath.WEIGHTS) {
				hasWeightAnim = true;
			}
		}

		boolean hasSkinnedMesh = false;
		for (final MeshInstanceRef ref : meshInstances) {
			if (ref.skinIndex >= 0 && ref.skinIndex < skins.length) {
				hasSkinnedMesh = true;
				break;
			}
		}

		final boolean hasAnimations = !channels.isEmpty() && clipDuration > 1e-6d;
		final boolean hasMaterials = matResult.hasExplicitMaterials || matResult.hasVertexColors;

		if (!hasAnimations && !hasSkinnedMesh) {
			// Pure static asset: pre-bake normalized transforms directly into one merged NodePart for minimal draw calls
			final MeshSceneData.NodePart merged = bakeFrameNodePart(meshInstances, meshes, skins, nodes, sceneRoots,
					List.of(), 0.0, rootNormalizeMatrix);
			final MeshSceneData scene =
					new MeshSceneData(new MeshSceneData.NodePart[] { merged }, null, null, 0d, hasMaterials);
			return new LoadedGltf(scene, normMinX, normMaxX, normMinY, normMaxY, normMinZ, normMaxZ);
		}

		if (hasAnimations && !hasSkinnedMesh && !hasWeightAnim) {
			// Rigid node hierarchy animation: keep node-local primitives and evaluate per-part matrices on demand
			final MeshSceneData.NodePart[] parts = new MeshSceneData.NodePart[meshInstances.size()];
			final int[] partNodeIndices = new int[meshInstances.size()];
			for (int i = 0; i < meshInstances.size(); i++) {
				final MeshInstanceRef ref = meshInstances.get(i);
				partNodeIndices[i] = ref.nodeIndex;
				final RawPrimitive[] rawPrims = meshes[ref.meshIndex];
				final MeshSceneData.PrimitiveSlice[] slices = new MeshSceneData.PrimitiveSlice[rawPrims.length];
				for (int p = 0; p < rawPrims.length; p++) {
					slices[p] = toPrimitiveSlice(rawPrims[p], rawPrims[p].positions, rawPrims[p].normals);
				}
				final float[] restNormMat = mulMat4(rootNormalizeMatrix, restWorldGltf[ref.nodeIndex]);
				parts[i] = new MeshSceneData.NodePart(slices, restNormMat);
			}

			final double finalDuration = clipDuration;
			final MeshSceneData.RigidTransformEvaluator evaluator = timeSeconds -> {
				final double wrapped = wrapTime(timeSeconds, finalDuration);
				final float[][] worldGltf = evaluateAllNodeWorldMatrices(nodes, sceneRoots, channels, wrapped, null);
				final float[][] out = new float[partNodeIndices.length][];
				for (int i = 0; i < partNodeIndices.length; i++) {
					out[i] = mulMat4(rootNormalizeMatrix, worldGltf[partNodeIndices[i]]);
				}
				return out;
			};

			final MeshSceneData scene = new MeshSceneData(parts, evaluator, null, clipDuration, hasMaterials);
			return new LoadedGltf(scene, normMinX, normMaxX, normMinY, normMaxY, normMinZ, normMaxZ);
		}

		// Skinned and/or morph-target asset: bake rest/frame-0 part plus a bounded loop of deformed static pose frames
		final MeshSceneData.NodePart restPart = bakeFrameNodePart(meshInstances, meshes, skins, nodes, sceneRoots,
				channels, 0.0, rootNormalizeMatrix);
		MeshSceneData.NodePart[][] poseFrames = null;
		if (hasAnimations) {
			final int frameCount =
					Math.clamp((int) Math.round(clipDuration * BAKED_FPS), MIN_BAKED_FRAMES, MAX_BAKED_FRAMES);
			poseFrames = new MeshSceneData.NodePart[frameCount][1];
			poseFrames[0][0] = restPart;
			for (int f = 1; f < frameCount; f++) {
				final double t = (f * clipDuration) / frameCount;
				poseFrames[f][0] = bakeFrameNodePart(meshInstances, meshes, skins, nodes, sceneRoots, channels, t,
						rootNormalizeMatrix);
			}
		}
		final MeshSceneData scene = new MeshSceneData(new MeshSceneData.NodePart[] { restPart }, null, poseFrames,
				hasAnimations ? clipDuration : 0d, hasMaterials);
		return new LoadedGltf(scene, normMinX, normMaxX, normMinY, normMaxY, normMinZ, normMaxZ);
	}

	private static double wrapTime(final double timeSeconds, final double duration) {
		if (duration <= 1e-9d || !Double.isFinite(timeSeconds) || timeSeconds <= 0d) return 0d;
		if (timeSeconds <= duration) return timeSeconds;
		return timeSeconds % duration;
	}

	// -------------------------------------------------------------------------
	// Deformed / static pose baking
	// -------------------------------------------------------------------------

	private static MeshSceneData.NodePart bakeFrameNodePart(final List<MeshInstanceRef> meshInstances,
			final RawPrimitive[][] meshes, final SkinDef[] skins, final NodeDef[] nodes, final int[] sceneRoots,
			final List<AnimChannel> channels, final double timeSeconds, final float[] rootNormalizeMatrix) {
		final float[][] dynamicWeights = new float[nodes.length][];
		final float[][] worldGltf =
				evaluateAllNodeWorldMatrices(nodes, sceneRoots, channels, timeSeconds, dynamicWeights);

		// Group baked triangles by MaterialSlice so multi-node static or skinned meshes coalesce per material
		final Map<MeshSceneData.MaterialSlice, MergedSliceAcc> byMat = new java.util.LinkedHashMap<>();

		for (final MeshInstanceRef ref : meshInstances) {
			final RawPrimitive[] prims = meshes[ref.meshIndex];
			final float[] weights = dynamicWeights[ref.nodeIndex] != null ? dynamicWeights[ref.nodeIndex]
					: nodes[ref.nodeIndex].baseWeights;
			final SkinDef skin = (ref.skinIndex >= 0 && ref.skinIndex < skins.length) ? skins[ref.skinIndex] : null;

			float[][] jointMatricesNorm = null;
			if (skin != null && skin.joints.length > 0) {
				jointMatricesNorm = new float[skin.joints.length][];
				for (int j = 0; j < skin.joints.length; j++) {
					final int jointNode = skin.joints[j];
					final float[] jWorld = (jointNode >= 0 && jointNode < worldGltf.length) ? worldGltf[jointNode]
							: MeshSceneData.IDENTITY_MAT4;
					final float[] ibm = j < skin.inverseBindMatrices.length ? skin.inverseBindMatrices[j]
							: MeshSceneData.IDENTITY_MAT4;
					jointMatricesNorm[j] = mulMat4(rootNormalizeMatrix, mulMat4(jWorld, ibm));
				}
			}
			final float[] rigidNormMat = mulMat4(rootNormalizeMatrix, worldGltf[ref.nodeIndex]);
			final float[] rigidNormalMat = computeNormalMat3(rigidNormMat);

			for (final RawPrimitive prim : prims) {
				final int vCount = prim.positions.length / 3;
				if (vCount == 0 || prim.indices.length < 3) continue;

				// 1. Apply morph target deltas if present
				float[] srcPos = prim.positions;
				float[] srcNorm = prim.normals;
				if (weights != null && weights.length > 0 && prim.morphPosDeltas != null) {
					srcPos = Arrays.copyOf(prim.positions, prim.positions.length);
					final int targets = Math.min(weights.length, prim.morphPosDeltas.length);
					for (int t = 0; t < targets; t++) {
						final float w = weights[t];
						if (Math.abs(w) <= 1e-6f) continue;
						final float[] delta = prim.morphPosDeltas[t];
						if (delta != null) {
							final int len = Math.min(srcPos.length, delta.length);
							for (int k = 0; k < len; k++) { srcPos[k] += w * delta[k]; }
						}
					}
					if (srcNorm != null && prim.morphNormDeltas != null) {
						srcNorm = Arrays.copyOf(srcNorm, srcNorm.length);
						final int nTargets = Math.min(weights.length, prim.morphNormDeltas.length);
						for (int t = 0; t < nTargets; t++) {
							final float w = weights[t];
							if (Math.abs(w) <= 1e-6f) continue;
							final float[] nDelta = prim.morphNormDeltas[t];
							if (nDelta != null) {
								final int len = Math.min(srcNorm.length, nDelta.length);
								for (int k = 0; k < len; k++) { srcNorm[k] += w * nDelta[k]; }
							}
						}
					}
				}

				// 2. Transform positions (and normals if present) via linear-blend skinning or rigid node matrix
				final float[] outPos = new float[vCount * 3];
				float[] outNorm = srcNorm != null ? new float[vCount * 3] : null;

				if (jointMatricesNorm != null && prim.joints4 != null && prim.weights4 != null) {
					for (int v = 0; v < vCount; v++) {
						final int p3 = v * 3;
						final int j4 = v * 4;
						final float px = srcPos[p3], py = srcPos[p3 + 1], pz = srcPos[p3 + 2];
						final float nx = srcNorm != null ? srcNorm[p3] : 0f;
						final float ny = srcNorm != null ? srcNorm[p3 + 1] : 0f;
						final float nz = srcNorm != null ? srcNorm[p3 + 2] : 1f;

						float w0 = prim.weights4[j4], w1 = prim.weights4[j4 + 1], w2 = prim.weights4[j4 + 2],
								w3 = prim.weights4[j4 + 3];
						final float wSum = w0 + w1 + w2 + w3;
						if (wSum > 1e-6f) {
							final float inv = 1f / wSum;
							w0 *= inv;
							w1 *= inv;
							w2 *= inv;
							w3 *= inv;
						} else {
							w0 = 1f;
						}
						final float[] ws = { w0, w1, w2, w3 };
						float bx = 0f, by = 0f, bz = 0f;
						float bnx = 0f, bny = 0f, bnz = 0f;
						for (int k = 0; k < 4; k++) {
							final float wk = ws[k];
							if (wk <= 1e-6f) continue;
							final int ji = Math.clamp(prim.joints4[j4 + k], 0, jointMatricesNorm.length - 1);
							final float[] jm = jointMatricesNorm[ji];
							bx += wk * (jm[0] * px + jm[4] * py + jm[8] * pz + jm[12]);
							by += wk * (jm[1] * px + jm[5] * py + jm[9] * pz + jm[13]);
							bz += wk * (jm[2] * px + jm[6] * py + jm[10] * pz + jm[14]);
							if (outNorm != null) {
								bnx += wk * (jm[0] * nx + jm[4] * ny + jm[8] * nz);
								bny += wk * (jm[1] * nx + jm[5] * ny + jm[9] * nz);
								bnz += wk * (jm[2] * nx + jm[6] * ny + jm[10] * nz);
							}
						}
						outPos[p3] = bx;
						outPos[p3 + 1] = by;
						outPos[p3 + 2] = bz;
						if (outNorm != null) {
							writeNormalized(outNorm, p3, bnx, bny, bnz);
						}
					}
				} else {
					for (int v = 0; v < vCount; v++) {
						final int p3 = v * 3;
						final float px = srcPos[p3], py = srcPos[p3 + 1], pz = srcPos[p3 + 2];
						outPos[p3] = rigidNormMat[0] * px + rigidNormMat[4] * py + rigidNormMat[8] * pz
								+ rigidNormMat[12];
						outPos[p3 + 1] = rigidNormMat[1] * px + rigidNormMat[5] * py + rigidNormMat[9] * pz
								+ rigidNormMat[13];
						outPos[p3 + 2] = rigidNormMat[2] * px + rigidNormMat[6] * py + rigidNormMat[10] * pz
								+ rigidNormMat[14];
						if (outNorm != null) {
							final float nx = srcNorm[p3], ny = srcNorm[p3 + 1], nz = srcNorm[p3 + 2];
							final float tnx = rigidNormalMat[0] * nx + rigidNormalMat[3] * ny + rigidNormalMat[6] * nz;
							final float tny = rigidNormalMat[1] * nx + rigidNormalMat[4] * ny + rigidNormalMat[7] * nz;
							final float tnz = rigidNormalMat[2] * nx + rigidNormalMat[5] * ny + rigidNormalMat[8] * nz;
							writeNormalized(outNorm, p3, tnx, tny, tnz);
						}
					}
				}

				final MergedSliceAcc acc = byMat.computeIfAbsent(prim.material, MergedSliceAcc::new);
				acc.append(outPos, outNorm, prim.uvs, prim.colorsRgba, prim.indices);
			}
		}

		final List<MeshSceneData.PrimitiveSlice> built = new ArrayList<>(byMat.size());
		for (final MergedSliceAcc acc : byMat.values()) {
			if (acc.indexCount > 0) { built.add(acc.build()); }
		}
		return new MeshSceneData.NodePart(built.toArray(MeshSceneData.PrimitiveSlice[]::new),
				MeshSceneData.IDENTITY_MAT4);
	}

	private static MeshSceneData.PrimitiveSlice toPrimitiveSlice(final RawPrimitive raw, final float[] positions,
			final float[] normals) {
		if (normals != null) {
			return new MeshSceneData.PrimitiveSlice(raw.material, positions, normals, raw.uvs, raw.colorsRgba,
					raw.indices);
		}
		// Unindexed flat expansion so faces without authored normals keep crisp facet shading
		final MergedSliceAcc acc = new MergedSliceAcc(raw.material);
		acc.append(positions, null, raw.uvs, raw.colorsRgba, raw.indices);
		return acc.build();
	}

	private static final class MergedSliceAcc {
		final MeshSceneData.MaterialSlice material;
		float[] positions = new float[192];
		float[] normals = new float[192];
		float[] uvs = new float[128];
		int[] colors;
		boolean hasUvs;
		boolean hasColors;
		int vertexCount;
		int[] indices = new int[192];
		int indexCount;

		MergedSliceAcc(final MeshSceneData.MaterialSlice material) {
			this.material = material;
		}

		void append(final float[] srcPos, final float[] srcNorm, final float[] srcUv, final int[] srcCol,
				final int[] srcIdx) {
			if (srcUv != null) { hasUvs = true; }
			if (srcCol != null && !hasColors) {
				hasColors = true;
				colors = new int[Math.max(64, vertexCount)];
				Arrays.fill(colors, 0, vertexCount, 0xFFFFFFFF);
			}
			if (srcNorm != null) {
				final int vAdd = srcPos.length / 3;
				ensureVertices(vertexCount + vAdd);
				final int base = vertexCount;
				System.arraycopy(srcPos, 0, positions, base * 3, vAdd * 3);
				System.arraycopy(srcNorm, 0, normals, base * 3, vAdd * 3);
				if (srcUv != null) {
					System.arraycopy(srcUv, 0, uvs, base * 2, Math.min(srcUv.length, vAdd * 2));
				}
				if (hasColors) {
					if (srcCol != null) {
						System.arraycopy(srcCol, 0, colors, base, Math.min(srcCol.length, vAdd));
					} else {
						Arrays.fill(colors, base, base + vAdd, 0xFFFFFFFF);
					}
				}
				vertexCount += vAdd;
				ensureIndices(indexCount + srcIdx.length);
				for (final int idx : srcIdx) { indices[indexCount++] = base + idx; }
			} else {
				// Generate flat per-triangle normals
				final int triCount = srcIdx.length / 3;
				ensureVertices(vertexCount + triCount * 3);
				ensureIndices(indexCount + triCount * 3);
				final int srcVerts = srcPos.length / 3;
				for (int t = 0; t < triCount; t++) {
					final int i0 = srcIdx[t * 3], i1 = srcIdx[t * 3 + 1], i2 = srcIdx[t * 3 + 2];
					if (i0 < 0 || i0 >= srcVerts || i1 < 0 || i1 >= srcVerts || i2 < 0 || i2 >= srcVerts) continue;
					final float x0 = srcPos[i0 * 3], y0 = srcPos[i0 * 3 + 1], z0 = srcPos[i0 * 3 + 2];
					final float x1 = srcPos[i1 * 3], y1 = srcPos[i1 * 3 + 1], z1 = srcPos[i1 * 3 + 2];
					final float x2 = srcPos[i2 * 3], y2 = srcPos[i2 * 3 + 1], z2 = srcPos[i2 * 3 + 2];
					final float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
					final float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
					float nx = e1y * e2z - e1z * e2y;
					float ny = e1z * e2x - e1x * e2z;
					float nz = e1x * e2y - e1y * e2x;
					final float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
					if (len > 1e-12f) {
						nx /= len;
						ny /= len;
						nz /= len;
					} else {
						nx = 0f;
						ny = 0f;
						nz = 1f;
					}
					final int[] corners = { i0, i1, i2 };
					for (final int ci : corners) {
						final int dst = vertexCount++;
						positions[dst * 3] = srcPos[ci * 3];
						positions[dst * 3 + 1] = srcPos[ci * 3 + 1];
						positions[dst * 3 + 2] = srcPos[ci * 3 + 2];
						normals[dst * 3] = nx;
						normals[dst * 3 + 1] = ny;
						normals[dst * 3 + 2] = nz;
						if (srcUv != null && ci * 2 + 1 < srcUv.length) {
							uvs[dst * 2] = srcUv[ci * 2];
							uvs[dst * 2 + 1] = srcUv[ci * 2 + 1];
						}
						if (hasColors) {
							colors[dst] = (srcCol != null && ci < srcCol.length) ? srcCol[ci] : 0xFFFFFFFF;
						}
						indices[indexCount++] = dst;
					}
				}
			}
		}

		private void ensureVertices(final int needed) {
			if (needed * 3 > positions.length) {
				final int cap = Math.max(needed, positions.length / 3 * 2);
				positions = Arrays.copyOf(positions, cap * 3);
				normals = Arrays.copyOf(normals, cap * 3);
				uvs = Arrays.copyOf(uvs, cap * 2);
				if (hasColors) { colors = Arrays.copyOf(colors, cap); }
			} else if (hasColors && needed > colors.length) {
				colors = Arrays.copyOf(colors, Math.max(needed, colors.length * 2));
			}
		}

		private void ensureIndices(final int needed) {
			if (needed > indices.length) {
				indices = Arrays.copyOf(indices, Math.max(needed, indices.length * 2));
			}
		}

		MeshSceneData.PrimitiveSlice build() {
			return new MeshSceneData.PrimitiveSlice(material, Arrays.copyOf(positions, vertexCount * 3),
					Arrays.copyOf(normals, vertexCount * 3), hasUvs ? Arrays.copyOf(uvs, vertexCount * 2) : null,
					hasColors ? Arrays.copyOf(colors, vertexCount) : null, Arrays.copyOf(indices, indexCount));
		}
	}

	// -------------------------------------------------------------------------
	// Buffers, Accessors, Images & Materials
	// -------------------------------------------------------------------------

	private static byte[][] decodeBuffers(final JsonNode buffersNode, final byte[] binChunk, final File parentDir)
			throws IOException {
		if (buffersNode == null || !buffersNode.isArray() || buffersNode.isEmpty()) {
			return binChunk != null ? new byte[][] { binChunk } : new byte[0][];
		}
		final byte[][] result = new byte[buffersNode.size()][];
		for (int i = 0; i < buffersNode.size(); i++) {
			final JsonNode bNode = buffersNode.get(i);
			final JsonNode uriNode = bNode.get("uri");
			if (uriNode == null || uriNode.isNull()) {
				if (i == 0 && binChunk != null) {
					result[i] = binChunk;
				} else {
					result[i] = new byte[Math.max(0, bNode.path("byteLength").asInt(0))];
				}
			} else {
				result[i] = resolveUriBytes(uriNode.asText(), parentDir);
			}
		}
		return result;
	}

	private static File resolveRelativeFile(final String uri, final File parentDir) {
		String relPath = uri;
		try {
			final String decoded = URI.create(uri).getPath();
			if (decoded != null && !decoded.isEmpty()) { relPath = decoded; }
		} catch (final IllegalArgumentException ignored) {
			try {
				relPath = java.net.URLDecoder.decode(uri, StandardCharsets.UTF_8);
			} catch (final IllegalArgumentException ignored2) {}
		}
		return parentDir != null ? new File(parentDir, relPath) : new File(relPath);
	}

	private static byte[] resolveUriBytes(final String uri, final File parentDir) throws IOException {
		if (uri.startsWith("data:")) {
			final int comma = uri.indexOf(',');
			if (comma < 0) throw new IOException("Malformed data URI in glTF");
			return Base64.getMimeDecoder().decode(uri.substring(comma + 1));
		}
		return Files.readAllBytes(resolveRelativeFile(uri, parentDir).toPath());
	}

	private static int accessorArity(final String type) {
		return switch (type) {
			case "SCALAR" -> 1;
			case "VEC2" -> 2;
			case "VEC3" -> 3;
			case "VEC4", "MAT2" -> 4;
			case "MAT3" -> 9;
			case "MAT4" -> 16;
			default -> throw new IllegalArgumentException("Unknown glTF accessor type: " + type);
		};
	}

	private static int componentByteSize(final int compType) {
		return switch (compType) {
			case COMP_BYTE, COMP_UBYTE -> 1;
			case COMP_SHORT, COMP_USHORT -> 2;
			case COMP_UINT, COMP_FLOAT -> 4;
			default -> throw new IllegalArgumentException("Unsupported glTF componentType: " + compType);
		};
	}

	private static float readComponentAsFloat(final ByteBuffer buf, final int pos, final int compType,
			final boolean normalized) {
		return switch (compType) {
			case COMP_FLOAT -> buf.getFloat(pos);
			case COMP_BYTE -> {
				final byte v = buf.get(pos);
				yield normalized ? Math.max(v / 127f, -1f) : v;
			}
			case COMP_UBYTE -> {
				final int v = buf.get(pos) & 0xFF;
				yield normalized ? v / 255f : v;
			}
			case COMP_SHORT -> {
				final short v = buf.getShort(pos);
				yield normalized ? Math.max(v / 32767f, -1f) : v;
			}
			case COMP_USHORT -> {
				final int v = buf.getShort(pos) & 0xFFFF;
				yield normalized ? v / 65535f : v;
			}
			case COMP_UINT -> {
				final long v = buf.getInt(pos) & 0xFFFFFFFFL;
				yield normalized ? (float) (v / 4294967295.0) : (float) v;
			}
			default -> 0f;
		};
	}

	private static int readComponentAsInt(final ByteBuffer buf, final int pos, final int compType) {
		return switch (compType) {
			case COMP_BYTE -> buf.get(pos);
			case COMP_UBYTE -> buf.get(pos) & 0xFF;
			case COMP_SHORT -> buf.getShort(pos);
			case COMP_USHORT -> buf.getShort(pos) & 0xFFFF;
			case COMP_UINT -> buf.getInt(pos);
			case COMP_FLOAT -> Math.round(buf.getFloat(pos));
			default -> 0;
		};
	}

	private static float[] readAccessorFloats(final JsonNode root, final byte[][] buffers, final int accessorIndex) {
		final JsonNode accessors = root.get("accessors");
		if (accessors == null || accessorIndex < 0 || accessorIndex >= accessors.size()) return new float[0];
		final JsonNode acc = accessors.get(accessorIndex);
		final int count = acc.path("count").asInt(0);
		final int compType = acc.path("componentType").asInt(COMP_FLOAT);
		final boolean normalized = acc.path("normalized").asBoolean(false);
		final int arity = accessorArity(acc.path("type").asText("SCALAR"));
		final int compSize = componentByteSize(compType);
		final float[] out = new float[count * arity];

		if (acc.has("bufferView")) {
			final int bvIdx = acc.get("bufferView").asInt(-1);
			final JsonNode bvs = root.path("bufferViews");
			if (bvIdx < 0 || bvIdx >= bvs.size()) {
				throw new IllegalArgumentException("glTF accessor bufferView index out of bounds: " + bvIdx);
			}
			final JsonNode bv = bvs.get(bvIdx);
			final int bufIdx = bv.path("buffer").asInt(0);
			if (bufIdx < 0 || bufIdx >= buffers.length || buffers[bufIdx] == null) {
				throw new IllegalArgumentException("glTF bufferView buffer index out of bounds: " + bufIdx);
			}
			final byte[] raw = buffers[bufIdx];
			final ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
			final int baseOffset = bv.path("byteOffset").asInt(0) + acc.path("byteOffset").asInt(0);
			final int elemBytes = arity * compSize;
			final int stride = bv.path("byteStride").asInt(0) > 0 ? bv.get("byteStride").asInt() : elemBytes;
			if (baseOffset < 0 || (count > 0 && baseOffset + (long) (count - 1) * stride + elemBytes > raw.length)) {
				throw new IllegalArgumentException("glTF accessor exceeds backing buffer bounds");
			}
			for (int i = 0; i < count; i++) {
				final int elemStart = baseOffset + i * stride;
				for (int c = 0; c < arity; c++) {
					out[i * arity + c] = readComponentAsFloat(bb, elemStart + c * compSize, compType, normalized);
				}
			}
		}

		// Sparse overrides (glTF 2.0 section 3.6.2.3)
		if (acc.has("sparse")) {
			final JsonNode sparse = acc.get("sparse");
			final int sCount = sparse.path("count").asInt(0);
			final JsonNode sIdxNode = sparse.get("indices");
			final JsonNode sValNode = sparse.get("values");
			if (sCount > 0 && sIdxNode != null && sValNode != null) {
				final JsonNode idxBv = root.path("bufferViews").get(sIdxNode.get("bufferView").asInt());
				final int idxComp = sIdxNode.path("componentType").asInt(COMP_USHORT);
				final int idxSize = componentByteSize(idxComp);
				final int idxBase = idxBv.path("byteOffset").asInt(0) + sIdxNode.path("byteOffset").asInt(0);
				final ByteBuffer idxBb =
						ByteBuffer.wrap(buffers[idxBv.path("buffer").asInt(0)]).order(ByteOrder.LITTLE_ENDIAN);

				final JsonNode valBv = root.path("bufferViews").get(sValNode.get("bufferView").asInt());
				final int valBase = valBv.path("byteOffset").asInt(0) + sValNode.path("byteOffset").asInt(0);
				final int valStride =
						valBv.path("byteStride").asInt(0) > 0 ? valBv.get("byteStride").asInt() : arity * compSize;
				final ByteBuffer valBb =
						ByteBuffer.wrap(buffers[valBv.path("buffer").asInt(0)]).order(ByteOrder.LITTLE_ENDIAN);

				for (int s = 0; s < sCount; s++) {
					final int targetIdx = readComponentAsInt(idxBb, idxBase + s * idxSize, idxComp);
					if (targetIdx < 0 || targetIdx >= count) continue;
					final int elemStart = valBase + s * valStride;
					for (int c = 0; c < arity; c++) {
						out[targetIdx * arity + c] =
								readComponentAsFloat(valBb, elemStart + c * compSize, compType, normalized);
					}
				}
			}
		}
		return out;
	}

	private static int[] readAccessorInts(final JsonNode root, final byte[][] buffers, final int accessorIndex) {
		final JsonNode accessors = root.get("accessors");
		if (accessors == null || accessorIndex < 0 || accessorIndex >= accessors.size()) return new int[0];
		final JsonNode acc = accessors.get(accessorIndex);
		final int count = acc.path("count").asInt(0);
		final int compType = acc.path("componentType").asInt(COMP_USHORT);
		final int arity = accessorArity(acc.path("type").asText("SCALAR"));
		final int compSize = componentByteSize(compType);
		final int[] out = new int[count * arity];

		if (acc.has("bufferView")) {
			final int bvIdx = acc.get("bufferView").asInt(-1);
			final JsonNode bvs = root.path("bufferViews");
			if (bvIdx < 0 || bvIdx >= bvs.size()) {
				throw new IllegalArgumentException("glTF accessor bufferView index out of bounds: " + bvIdx);
			}
			final JsonNode bv = bvs.get(bvIdx);
			final int bufIdx = bv.path("buffer").asInt(0);
			if (bufIdx < 0 || bufIdx >= buffers.length || buffers[bufIdx] == null) {
				throw new IllegalArgumentException("glTF bufferView buffer index out of bounds: " + bufIdx);
			}
			final byte[] raw = buffers[bufIdx];
			final ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
			final int baseOffset = bv.path("byteOffset").asInt(0) + acc.path("byteOffset").asInt(0);
			final int elemBytes = arity * compSize;
			final int stride = bv.path("byteStride").asInt(0) > 0 ? bv.get("byteStride").asInt() : elemBytes;
			if (baseOffset < 0 || (count > 0 && baseOffset + (long) (count - 1) * stride + elemBytes > raw.length)) {
				throw new IllegalArgumentException("glTF index accessor exceeds backing buffer bounds");
			}
			for (int i = 0; i < count; i++) {
				final int elemStart = baseOffset + i * stride;
				for (int c = 0; c < arity; c++) {
					out[i * arity + c] = readComponentAsInt(bb, elemStart + c * compSize, compType);
				}
			}
		}
		return out;
	}

	private record MaterialBuildResult(MeshSceneData.MaterialSlice[] materials, boolean hasExplicitMaterials,
			boolean hasVertexColors) {}

	private static MaterialBuildResult decodeMaterials(final JsonNode root, final byte[][] buffers,
			final File parentDir, final String sourceId) {
		boolean hasColors = false;
		final JsonNode meshesNode = root.get("meshes");
		if (meshesNode != null && meshesNode.isArray()) {
			for (final JsonNode m : meshesNode) {
				for (final JsonNode p : m.path("primitives")) {
					if (p.path("attributes").has("COLOR_0")) {
						hasColors = true;
						break;
					}
				}
			}
		}

		final JsonNode matsNode = root.get("materials");
		if (matsNode == null || !matsNode.isArray() || matsNode.isEmpty()) {
			return new MaterialBuildResult(new MeshSceneData.MaterialSlice[0], false, hasColors);
		}

		final JsonNode texturesNode = root.get("textures");
		final JsonNode imagesNode = root.get("images");
		final Map<Integer, BufferedImage> embeddedImageCache = new HashMap<>();

		final MeshSceneData.MaterialSlice[] mats = new MeshSceneData.MaterialSlice[matsNode.size()];
		for (int i = 0; i < matsNode.size(); i++) {
			final JsonNode mat = matsNode.get(i);
			float r = 1f, g = 1f, b = 1f, a = 1f;
			final JsonNode pbr = mat.get("pbrMetallicRoughness");
			int texIdx = -1;
			if (pbr != null) {
				final JsonNode bcf = pbr.get("baseColorFactor");
				if (bcf != null && bcf.isArray() && bcf.size() >= 4) {
					r = (float) bcf.get(0).asDouble(1.0);
					g = (float) bcf.get(1).asDouble(1.0);
					b = (float) bcf.get(2).asDouble(1.0);
					a = (float) bcf.get(3).asDouble(1.0);
				}
				final JsonNode bct = pbr.get("baseColorTexture");
				if (bct != null && bct.has("index")) {
					texIdx = bct.get("index").asInt(-1);
				}
			}
			final String alphaMode = mat.path("alphaMode").asText("OPAQUE");
			if ("OPAQUE".equals(alphaMode)) { a = 1f; }
			final boolean alphaBlend = "BLEND".equals(alphaMode) || a < 0.995f;

			float er = 0f, eg = 0f, eb = 0f;
			final JsonNode em = mat.get("emissiveFactor");
			if (em != null && em.isArray() && em.size() >= 3) {
				er = (float) em.get(0).asDouble(0.0);
				eg = (float) em.get(1).asDouble(0.0);
				eb = (float) em.get(2).asDouble(0.0);
			}

			BufferedImage embeddedTex = null;
			String externalPath = null;
			String cacheId = null;

			if (texIdx >= 0 && texturesNode != null && texIdx < texturesNode.size()) {
				final int imgIdx = texturesNode.get(texIdx).path("source").asInt(-1);
				if (imgIdx >= 0 && imagesNode != null && imgIdx < imagesNode.size()) {
					final JsonNode imgNode = imagesNode.get(imgIdx);
					if (imgNode.has("bufferView")) {
						embeddedTex = embeddedImageCache.computeIfAbsent(imgIdx, idx -> {
							final JsonNode bv = root.path("bufferViews").get(imgNode.get("bufferView").asInt());
							final byte[] buf = buffers[bv.path("buffer").asInt(0)];
							final int off = bv.path("byteOffset").asInt(0);
							final int len = bv.path("byteLength").asInt(0);
							try {
								return ImageIO.read(new ByteArrayInputStream(buf, off, len));
							} catch (final IOException e) {
								return null;
							}
						});
						if (embeddedTex != null) { cacheId = sourceId + "#img" + imgIdx; }
					} else if (imgNode.has("uri")) {
						final String uri = imgNode.get("uri").asText();
						if (uri.startsWith("data:")) {
							embeddedTex = embeddedImageCache.computeIfAbsent(imgIdx, idx -> {
								try {
									return ImageIO.read(new ByteArrayInputStream(resolveUriBytes(uri, parentDir)));
								} catch (final IOException e) {
									return null;
								}
							});
							if (embeddedTex != null) { cacheId = sourceId + "#img" + imgIdx; }
						} else {
							final File resolved = resolveRelativeFile(uri, parentDir);
							if (resolved.isFile()) {
								externalPath = resolved.getAbsolutePath();
								cacheId = externalPath;
							}
						}
					}
				}
			}

			mats[i] = new MeshSceneData.MaterialSlice(r, g, b, a, er, eg, eb, embeddedTex, externalPath, cacheId,
					alphaBlend);
		}
		return new MaterialBuildResult(mats, true, hasColors);
	}

	private static RawPrimitive[][] decodeMeshes(final JsonNode root, final byte[][] buffers,
			final MeshSceneData.MaterialSlice[] materials) {
		final JsonNode meshesNode = root.get("meshes");
		if (meshesNode == null || !meshesNode.isArray()) return new RawPrimitive[0][];
		final RawPrimitive[][] out = new RawPrimitive[meshesNode.size()][];
		for (int m = 0; m < meshesNode.size(); m++) {
			final JsonNode primsNode = meshesNode.get(m).get("primitives");
			if (primsNode == null || !primsNode.isArray()) {
				out[m] = new RawPrimitive[0];
				continue;
			}
			final List<RawPrimitive> list = new ArrayList<>(primsNode.size());
			for (int p = 0; p < primsNode.size(); p++) {
				final RawPrimitive decoded = decodePrimitive(root, buffers, materials, primsNode.get(p));
				if (decoded != null) { list.add(decoded); }
			}
			out[m] = list.toArray(RawPrimitive[]::new);
		}
		return out;
	}

	private static RawPrimitive decodePrimitive(final JsonNode root, final byte[][] buffers,
			final MeshSceneData.MaterialSlice[] materials, final JsonNode primNode) {
		final int mode = primNode.path("mode").asInt(MODE_TRIANGLES);
		if (mode != MODE_TRIANGLES && mode != MODE_TRIANGLE_STRIP && mode != MODE_TRIANGLE_FAN) return null;

		final JsonNode attrs = primNode.get("attributes");
		if (attrs == null || !attrs.has("POSITION")) return null;

		final float[] positions = readAccessorFloats(root, buffers, attrs.get("POSITION").asInt());
		final int vCount = positions.length / 3;
		if (vCount == 0) return null;

		final float[] normals =
				attrs.has("NORMAL") ? readAccessorFloats(root, buffers, attrs.get("NORMAL").asInt()) : null;
		final float[] uvs =
				attrs.has("TEXCOORD_0") ? readAccessorFloats(root, buffers, attrs.get("TEXCOORD_0").asInt()) : null;

		int[] colorsRgba = null;
		if (attrs.has("COLOR_0")) {
			final int colAccIdx = attrs.get("COLOR_0").asInt();
			final String colType = root.path("accessors").get(colAccIdx).path("type").asText("VEC4");
			final int colArity = accessorArity(colType);
			final float[] rawCol = readAccessorFloats(root, buffers, colAccIdx);
			if (rawCol.length >= vCount * colArity && colArity >= 3) {
				colorsRgba = new int[vCount];
				for (int i = 0; i < vCount; i++) {
					final int base = i * colArity;
					final int r = clampByte(rawCol[base] * 255f);
					final int g = clampByte(rawCol[base + 1] * 255f);
					final int b = clampByte(rawCol[base + 2] * 255f);
					final int a = colArity >= 4 ? clampByte(rawCol[base + 3] * 255f) : 255;
					colorsRgba[i] = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
				}
			} else {
				throw new IllegalArgumentException("glTF COLOR_0 accessor count is shorter than POSITION count");
			}
		}

		final int[] rawIndices;
		if (primNode.has("indices")) {
			rawIndices = readAccessorInts(root, buffers, primNode.get("indices").asInt());
		} else {
			rawIndices = new int[vCount];
			for (int i = 0; i < vCount; i++) { rawIndices[i] = i; }
		}
		final int[] indices = triangulateIndices(rawIndices, mode);
		if (indices.length < 3) return null;

		final int[] joints4 =
				attrs.has("JOINTS_0") ? readAccessorInts(root, buffers, attrs.get("JOINTS_0").asInt()) : null;
		final float[] weights4 =
				attrs.has("WEIGHTS_0") ? readAccessorFloats(root, buffers, attrs.get("WEIGHTS_0").asInt()) : null;

		float[][] morphPos = null;
		float[][] morphNorm = null;
		final JsonNode targetsNode = primNode.get("targets");
		if (targetsNode != null && targetsNode.isArray() && !targetsNode.isEmpty()) {
			morphPos = new float[targetsNode.size()][];
			morphNorm = new float[targetsNode.size()][];
			for (int t = 0; t < targetsNode.size(); t++) {
				final JsonNode tgt = targetsNode.get(t);
				if (tgt.has("POSITION")) {
					morphPos[t] = readAccessorFloats(root, buffers, tgt.get("POSITION").asInt());
				}
				if (tgt.has("NORMAL")) {
					morphNorm[t] = readAccessorFloats(root, buffers, tgt.get("NORMAL").asInt());
				}
			}
		}

		final int matIdx = primNode.path("material").asInt(-1);
		final MeshSceneData.MaterialSlice mat = (matIdx >= 0 && matIdx < materials.length) ? materials[matIdx]
				: MeshSceneData.MaterialSlice.DEFAULT_WHITE;

		return new RawPrimitive(mat, positions, normals, uvs, colorsRgba, indices, joints4, weights4, morphPos,
				morphNorm);
	}

	private static int[] triangulateIndices(final int[] raw, final int mode) {
		if (mode == MODE_TRIANGLES) {
			final int validLen = (raw.length / 3) * 3;
			return validLen == raw.length ? raw : Arrays.copyOf(raw, validLen);
		}
		if (raw.length < 3) return new int[0];
		final int triCount = raw.length - 2;
		final int[] tris = new int[triCount * 3];
		if (mode == MODE_TRIANGLE_FAN) {
			for (int i = 0; i < triCount; i++) {
				tris[i * 3] = raw[0];
				tris[i * 3 + 1] = raw[i + 1];
				tris[i * 3 + 2] = raw[i + 2];
			}
		} else if (mode == MODE_TRIANGLE_STRIP) {
			for (int i = 0; i < triCount; i++) {
				if ((i & 1) == 0) {
					tris[i * 3] = raw[i];
					tris[i * 3 + 1] = raw[i + 1];
					tris[i * 3 + 2] = raw[i + 2];
				} else {
					tris[i * 3] = raw[i + 1];
					tris[i * 3 + 1] = raw[i];
					tris[i * 3 + 2] = raw[i + 2];
				}
			}
		}
		return tris;
	}

	// -------------------------------------------------------------------------
	// Nodes, Skins & Keyframe Animations
	// -------------------------------------------------------------------------

	private static float[][] decodeMeshDefaultWeights(final JsonNode root) {
		final JsonNode meshesNode = root.get("meshes");
		if (meshesNode == null || !meshesNode.isArray()) return new float[0][];
		final float[][] res = new float[meshesNode.size()][];
		for (int i = 0; i < meshesNode.size(); i++) {
			final JsonNode wNode = meshesNode.get(i).get("weights");
			if (wNode != null && wNode.isArray()) {
				final float[] w = new float[wNode.size()];
				for (int k = 0; k < w.length; k++) { w[k] = (float) wNode.get(k).asDouble(0.0); }
				res[i] = w;
			}
		}
		return res;
	}

	private static NodeDef[] decodeNodes(final JsonNode root, final float[][] meshWeights) {
		final JsonNode nodesNode = root.get("nodes");
		if (nodesNode == null || !nodesNode.isArray()) return new NodeDef[0];
		final NodeDef[] nodes = new NodeDef[nodesNode.size()];
		for (int i = 0; i < nodes.length; i++) { nodes[i] = new NodeDef(); }

		for (int i = 0; i < nodes.length; i++) {
			final JsonNode n = nodesNode.get(i);
			final NodeDef def = nodes[i];
			def.meshIndex = n.path("mesh").asInt(-1);
			def.skinIndex = n.path("skin").asInt(-1);

			final JsonNode chNode = n.get("children");
			if (chNode != null && chNode.isArray()) {
				def.children = new int[chNode.size()];
				for (int c = 0; c < chNode.size(); c++) {
					final int childIdx = chNode.get(c).asInt(-1);
					def.children[c] = childIdx;
					if (childIdx >= 0 && childIdx < nodes.length) { nodes[childIdx].parent = i; }
				}
			}

			final JsonNode matNode = n.get("matrix");
			if (matNode != null && matNode.isArray() && matNode.size() == 16) {
				def.explicitMatrix = new float[16];
				for (int k = 0; k < 16; k++) { def.explicitMatrix[k] = (float) matNode.get(k).asDouble(); }
				decomposeTrs(def.explicitMatrix, def.baseTranslation, def.baseRotation, def.baseScale);
			} else {
				final JsonNode t = n.get("translation");
				if (t != null && t.isArray() && t.size() >= 3) {
					def.baseTranslation[0] = (float) t.get(0).asDouble();
					def.baseTranslation[1] = (float) t.get(1).asDouble();
					def.baseTranslation[2] = (float) t.get(2).asDouble();
				}
				final JsonNode r = n.get("rotation");
				if (r != null && r.isArray() && r.size() >= 4) {
					def.baseRotation[0] = (float) r.get(0).asDouble();
					def.baseRotation[1] = (float) r.get(1).asDouble();
					def.baseRotation[2] = (float) r.get(2).asDouble();
					def.baseRotation[3] = (float) r.get(3).asDouble();
					normalizeQuat(def.baseRotation);
				}
				final JsonNode s = n.get("scale");
				if (s != null && s.isArray() && s.size() >= 3) {
					def.baseScale[0] = (float) s.get(0).asDouble(1.0);
					def.baseScale[1] = (float) s.get(1).asDouble(1.0);
					def.baseScale[2] = (float) s.get(2).asDouble(1.0);
				}
			}

			final JsonNode wNode = n.get("weights");
			if (wNode != null && wNode.isArray()) {
				def.baseWeights = new float[wNode.size()];
				for (int k = 0; k < def.baseWeights.length; k++) {
					def.baseWeights[k] = (float) wNode.get(k).asDouble();
				}
			} else if (def.meshIndex >= 0 && def.meshIndex < meshWeights.length && meshWeights[def.meshIndex] != null) {
				def.baseWeights = Arrays.copyOf(meshWeights[def.meshIndex], meshWeights[def.meshIndex].length);
			}
		}
		return nodes;
	}

	private static SkinDef[] decodeSkins(final JsonNode root, final byte[][] buffers) {
		final JsonNode skinsNode = root.get("skins");
		if (skinsNode == null || !skinsNode.isArray()) return new SkinDef[0];
		final SkinDef[] skins = new SkinDef[skinsNode.size()];
		for (int i = 0; i < skins.length; i++) {
			final JsonNode s = skinsNode.get(i);
			final JsonNode jNode = s.get("joints");
			final int[] joints = jNode != null && jNode.isArray() ? new int[jNode.size()] : new int[0];
			for (int k = 0; k < joints.length; k++) { joints[k] = jNode.get(k).asInt(0); }

			final float[][] ibms = new float[joints.length][];
			if (s.has("inverseBindMatrices")) {
				final float[] flat = readAccessorFloats(root, buffers, s.get("inverseBindMatrices").asInt());
				for (int k = 0; k < joints.length; k++) {
					if (k * 16 + 16 <= flat.length) {
						ibms[k] = Arrays.copyOfRange(flat, k * 16, k * 16 + 16);
					} else {
						ibms[k] = MeshSceneData.IDENTITY_MAT4;
					}
				}
			} else {
				Arrays.fill(ibms, MeshSceneData.IDENTITY_MAT4);
			}
			skins[i] = new SkinDef(joints, ibms);
		}
		return skins;
	}

	private static List<AnimChannel> decodeFirstAnimation(final JsonNode root, final byte[][] buffers) {
		final JsonNode animsNode = root.get("animations");
		if (animsNode == null || !animsNode.isArray() || animsNode.isEmpty()) return List.of();
		final JsonNode anim = animsNode.get(0);
		final JsonNode samplersNode = anim.get("samplers");
		final JsonNode channelsNode = anim.get("channels");
		if (samplersNode == null || channelsNode == null || !samplersNode.isArray() || !channelsNode.isArray()) {
			return List.of();
		}

		final List<AnimChannel> list = new ArrayList<>(channelsNode.size());
		for (int i = 0; i < channelsNode.size(); i++) {
			final JsonNode ch = channelsNode.get(i);
			final JsonNode target = ch.get("target");
			if (target == null || !target.has("node")) continue;
			final int nodeIdx = target.get("node").asInt(-1);
			final String pathStr = target.path("path").asText("");
			final TargetPath path = switch (pathStr) {
				case "translation" -> TargetPath.TRANSLATION;
				case "rotation" -> TargetPath.ROTATION;
				case "scale" -> TargetPath.SCALE;
				case "weights" -> TargetPath.WEIGHTS;
				default -> null;
			};
			if (nodeIdx < 0 || path == null) continue;

			final int sampIdx = ch.path("sampler").asInt(-1);
			if (sampIdx < 0 || sampIdx >= samplersNode.size()) continue;
			final JsonNode samp = samplersNode.get(sampIdx);
			final float[] times = readAccessorFloats(root, buffers, samp.path("input").asInt(-1));
			final float[] values = readAccessorFloats(root, buffers, samp.path("output").asInt(-1));
			if (times.length == 0 || values.length == 0) continue;

			final Interp interp = switch (samp.path("interpolation").asText("LINEAR")) {
				case "STEP" -> Interp.STEP;
				case "CUBICSPLINE" -> Interp.CUBICSPLINE;
				default -> Interp.LINEAR;
			};
			final int divisor = interp == Interp.CUBICSPLINE ? times.length * 3 : times.length;
			final int stride = divisor > 0 ? values.length / divisor : 0;
			if (stride <= 0) continue;

			list.add(new AnimChannel(nodeIdx, path, interp, times, values, stride));
		}
		return list;
	}

	private static int[] resolveSceneRootNodes(final JsonNode root, final NodeDef[] nodes) {
		final JsonNode scenes = root.get("scenes");
		if (scenes != null && scenes.isArray() && !scenes.isEmpty()) {
			final int sceneIdx = Math.clamp(root.path("scene").asInt(0), 0, scenes.size() - 1);
			final JsonNode nList = scenes.get(sceneIdx).get("nodes");
			if (nList != null && nList.isArray()) {
				final int[] roots = new int[nList.size()];
				for (int i = 0; i < roots.length; i++) { roots[i] = nList.get(i).asInt(-1); }
				return roots;
			}
		}
		// Fallback: every node without a parent
		final List<Integer> roots = new ArrayList<>();
		for (int i = 0; i < nodes.length; i++) {
			if (nodes[i].parent < 0) { roots.add(i); }
		}
		return roots.stream().mapToInt(Integer::intValue).toArray();
	}

	private static void collectMeshInstances(final int nodeIdx, final NodeDef[] nodes, final int meshCount,
			final List<MeshInstanceRef> out) {
		if (nodeIdx < 0 || nodeIdx >= nodes.length) return;
		final NodeDef n = nodes[nodeIdx];
		if (n.meshIndex >= 0 && n.meshIndex < meshCount) {
			out.add(new MeshInstanceRef(nodeIdx, n.meshIndex, n.skinIndex));
		}
		for (final int child : n.children) {
			collectMeshInstances(child, nodes, meshCount, out);
		}
	}

	private static float[][] evaluateAllNodeWorldMatrices(final NodeDef[] nodes, final int[] sceneRoots,
			final List<AnimChannel> channels, final double timeSeconds, final float[][] outWeights) {
		final int nCount = nodes.length;
		final float[][] trans = new float[nCount][];
		final float[][] rot = new float[nCount][];
		final float[][] scale = new float[nCount][];
		final boolean[] trsAnimated = new boolean[nCount];

		for (int i = 0; i < nCount; i++) {
			trans[i] = Arrays.copyOf(nodes[i].baseTranslation, 3);
			rot[i] = Arrays.copyOf(nodes[i].baseRotation, 4);
			scale[i] = Arrays.copyOf(nodes[i].baseScale, 3);
		}

		final float t = (float) timeSeconds;
		for (final AnimChannel ch : channels) {
			if (ch.nodeIndex < 0 || ch.nodeIndex >= nCount) continue;
			switch (ch.path) {
				case TRANSLATION -> {
					sampleVectorChannel(ch, t, trans[ch.nodeIndex]);
					trsAnimated[ch.nodeIndex] = true;
				}
				case ROTATION -> {
					sampleQuaternionChannel(ch, t, rot[ch.nodeIndex]);
					trsAnimated[ch.nodeIndex] = true;
				}
				case SCALE -> {
					sampleVectorChannel(ch, t, scale[ch.nodeIndex]);
					trsAnimated[ch.nodeIndex] = true;
				}
				case WEIGHTS -> {
					if (outWeights != null) {
						final float[] w = new float[ch.valueStride];
						sampleVectorChannel(ch, t, w);
						outWeights[ch.nodeIndex] = w;
					}
				}
			}
		}

		final float[][] world = new float[nCount][];
		Arrays.fill(world, MeshSceneData.IDENTITY_MAT4);
		for (final int rootIdx : sceneRoots) {
			propagateWorldMatrices(rootIdx, MeshSceneData.IDENTITY_MAT4, nodes, trans, rot, scale, trsAnimated, world);
		}
		return world;
	}

	private static void propagateWorldMatrices(final int nodeIdx, final float[] parentWorld, final NodeDef[] nodes,
			final float[][] trans, final float[][] rot, final float[][] scale, final boolean[] trsAnimated,
			final float[][] outWorld) {
		if (nodeIdx < 0 || nodeIdx >= nodes.length) return;
		final NodeDef def = nodes[nodeIdx];
		final float[] local = (def.explicitMatrix != null && !trsAnimated[nodeIdx]) ? def.explicitMatrix
				: composeTrs(trans[nodeIdx], rot[nodeIdx], scale[nodeIdx]);
		final float[] currentWorld = mulMat4(parentWorld, local);
		outWorld[nodeIdx] = currentWorld;
		for (final int child : def.children) {
			propagateWorldMatrices(child, currentWorld, nodes, trans, rot, scale, trsAnimated, outWorld);
		}
	}

	private static int findKeyframeSegment(final float[] times, final float t) {
		int idx = Arrays.binarySearch(times, t);
		if (idx >= 0) return Math.min(idx, times.length - 2);
		final int ins = -idx - 1;
		return Math.clamp(ins - 1, 0, times.length - 2);
	}

	private static void sampleVectorChannel(final AnimChannel ch, final float t, final float[] dst) {
		final float[] times = ch.inputTimes;
		final float[] vals = ch.outputValues;
		final int stride = Math.min(dst.length, ch.valueStride);
		final int n = times.length;
		if (n == 1 || t <= times[0]) {
			final int off = ch.interp == Interp.CUBICSPLINE ? ch.valueStride : 0;
			System.arraycopy(vals, off, dst, 0, stride);
			return;
		}
		if (t >= times[n - 1]) {
			final int off = ch.interp == Interp.CUBICSPLINE ? ((n - 1) * 3 + 1) * ch.valueStride
					: (n - 1) * ch.valueStride;
			System.arraycopy(vals, off, dst, 0, stride);
			return;
		}
		final int k = findKeyframeSegment(times, t);
		if (ch.interp == Interp.STEP) {
			System.arraycopy(vals, k * ch.valueStride, dst, 0, stride);
			return;
		}
		final float dt = times[k + 1] - times[k];
		final float u = dt > 1e-9f ? (t - times[k]) / dt : 0f;
		if (ch.interp == Interp.CUBICSPLINE) {
			// Cubic Hermite spline per glTF 2.0 Appendix C: [inTangent, value, outTangent] per keyframe
			final float u2 = u * u;
			final float u3 = u2 * u;
			final float h00 = 2f * u3 - 3f * u2 + 1f;
			final float h10 = u3 - 2f * u2 + u;
			final float h01 = -2f * u3 + 3f * u2;
			final float h11 = u3 - u2;
			final int s = ch.valueStride;
			final int v0Off = (k * 3 + 1) * s;
			final int b0Off = (k * 3 + 2) * s;
			final int a1Off = ((k + 1) * 3) * s;
			final int v1Off = ((k + 1) * 3 + 1) * s;
			for (int c = 0; c < stride; c++) {
				dst[c] = h00 * vals[v0Off + c] + h10 * dt * vals[b0Off + c] + h01 * vals[v1Off + c]
						+ h11 * dt * vals[a1Off + c];
			}
		} else {
			final int o0 = k * ch.valueStride;
			final int o1 = (k + 1) * ch.valueStride;
			for (int c = 0; c < stride; c++) {
				dst[c] = vals[o0 + c] + u * (vals[o1 + c] - vals[o0 + c]);
			}
		}
	}

	private static void sampleQuaternionChannel(final AnimChannel ch, final float t, final float[] dst) {
		if (ch.interp == Interp.CUBICSPLINE || ch.interp == Interp.STEP || ch.inputTimes.length == 1
				|| t <= ch.inputTimes[0] || t >= ch.inputTimes[ch.inputTimes.length - 1]) {
			sampleVectorChannel(ch, t, dst);
			normalizeQuat(dst);
			return;
		}
		final int k = findKeyframeSegment(ch.inputTimes, t);
		final float dt = ch.inputTimes[k + 1] - ch.inputTimes[k];
		final float u = dt > 1e-9f ? (t - ch.inputTimes[k]) / dt : 0f;
		final int o0 = k * 4;
		final int o1 = (k + 1) * 4;
		final float[] v = ch.outputValues;
		float x0 = v[o0], y0 = v[o0 + 1], z0 = v[o0 + 2], w0 = v[o0 + 3];
		float x1 = v[o1], y1 = v[o1 + 1], z1 = v[o1 + 2], w1 = v[o1 + 3];
		float dot = x0 * x1 + y0 * y1 + z0 * z1 + w0 * w1;
		if (dot < 0f) {
			dot = -dot;
			x1 = -x1;
			y1 = -y1;
			z1 = -z1;
			w1 = -w1;
		}
		final float s0, s1;
		if (dot > 0.9995f) {
			s0 = 1f - u;
			s1 = u;
		} else {
			final double theta0 = Math.acos(Math.min(1.0, dot));
			final double theta = theta0 * u;
			final double sinTheta0 = Math.sin(theta0);
			s0 = (float) (Math.cos(theta) - dot * Math.sin(theta) / sinTheta0);
			s1 = (float) (Math.sin(theta) / sinTheta0);
		}
		dst[0] = s0 * x0 + s1 * x1;
		dst[1] = s0 * y0 + s1 * y1;
		dst[2] = s0 * z0 + s1 * z1;
		dst[3] = s0 * w0 + s1 * w1;
		normalizeQuat(dst);
	}

	// -------------------------------------------------------------------------
	// Compact Column-Major 4x4 Matrix & Quaternion Utilities
	// -------------------------------------------------------------------------

	private static void normalizeQuat(final float[] q) {
		final float len = (float) Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
		if (len > 1e-12f) {
			q[0] /= len;
			q[1] /= len;
			q[2] /= len;
			q[3] /= len;
		} else {
			q[0] = q[1] = q[2] = 0f;
			q[3] = 1f;
		}
	}

	private static float[] composeTrs(final float[] t, final float[] q, final float[] s) {
		final float x = q[0], y = q[1], z = q[2], w = q[3];
		final float x2 = x + x, y2 = y + y, z2 = z + z;
		final float xx = x * x2, xy = x * y2, xz = x * z2;
		final float yy = y * y2, yz = y * z2, zz = z * z2;
		final float wx = w * x2, wy = w * y2, wz = w * z2;
		final float sx = s[0], sy = s[1], sz = s[2];
		return new float[] {
				(1f - (yy + zz)) * sx, (xy + wz) * sx, (xz - wy) * sx, 0f,
				(xy - wz) * sy, (1f - (xx + zz)) * sy, (yz + wx) * sy, 0f,
				(xz + wy) * sz, (yz - wx) * sz, (1f - (xx + yy)) * sz, 0f,
				t[0], t[1], t[2], 1f
		};
	}

	private static void decomposeTrs(final float[] m, final float[] t, final float[] q, final float[] s) {
		t[0] = m[12];
		t[1] = m[13];
		t[2] = m[14];
		float sx = (float) Math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]);
		float sy = (float) Math.sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]);
		float sz = (float) Math.sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10]);
		final float det = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[4] * (m[1] * m[10] - m[2] * m[9])
				+ m[8] * (m[1] * m[6] - m[2] * m[5]);
		if (det < 0f) { sx = -sx; }
		s[0] = sx != 0f ? sx : 1f;
		s[1] = sy != 0f ? sy : 1f;
		s[2] = sz != 0f ? sz : 1f;
		final float r00 = m[0] / s[0], r10 = m[1] / s[0], r20 = m[2] / s[0];
		final float r01 = m[4] / s[1], r11 = m[5] / s[1], r21 = m[6] / s[1];
		final float r02 = m[8] / s[2], r12 = m[9] / s[2], r22 = m[10] / s[2];
		final float trace = r00 + r11 + r22;
		if (trace > 0f) {
			final float r = (float) Math.sqrt(trace + 1f) * 2f;
			q[3] = 0.25f * r;
			q[0] = (r21 - r12) / r;
			q[1] = (r02 - r20) / r;
			q[2] = (r10 - r01) / r;
		} else if (r00 > r11 && r00 > r22) {
			final float r = (float) Math.sqrt(1f + r00 - r11 - r22) * 2f;
			q[3] = (r21 - r12) / r;
			q[0] = 0.25f * r;
			q[1] = (r01 + r10) / r;
			q[2] = (r02 + r20) / r;
		} else if (r11 > r22) {
			final float r = (float) Math.sqrt(1f + r11 - r00 - r22) * 2f;
			q[3] = (r02 - r20) / r;
			q[0] = (r01 + r10) / r;
			q[1] = 0.25f * r;
			q[2] = (r12 + r21) / r;
		} else {
			final float r = (float) Math.sqrt(1f + r22 - r00 - r11) * 2f;
			q[3] = (r10 - r01) / r;
			q[0] = (r02 + r20) / r;
			q[1] = (r12 + r21) / r;
			q[2] = 0.25f * r;
		}
		normalizeQuat(q);
	}

	static float[] mulMat4(final float[] a, final float[] b) {
		final float[] out = new float[16];
		for (int col = 0; col < 4; col++) {
			final int c4 = col * 4;
			final float b0 = b[c4], b1 = b[c4 + 1], b2 = b[c4 + 2], b3 = b[c4 + 3];
			out[c4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3;
			out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3;
			out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3;
			out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3;
		}
		return out;
	}

	/** Cofactor matrix (column-major 3x3) for transforming normals under non-uniform scaling. */
	private static float[] computeNormalMat3(final float[] m) {
		final float a00 = m[0], a10 = m[1], a20 = m[2];
		final float a01 = m[4], a11 = m[5], a21 = m[6];
		final float a02 = m[8], a12 = m[9], a22 = m[10];
		final float c00 = a11 * a22 - a21 * a12;
		final float c10 = a21 * a02 - a01 * a22;
		final float c20 = a01 * a12 - a11 * a02;
		final float c01 = a20 * a12 - a10 * a22;
		final float c11 = a00 * a22 - a20 * a02;
		final float c21 = a10 * a02 - a00 * a12;
		final float c02 = a10 * a21 - a20 * a11;
		final float c12 = a20 * a01 - a00 * a21;
		final float c22 = a00 * a11 - a10 * a01;
		final float detSign = (a00 * c00 + a10 * c10 + a20 * c20) < 0f ? -1f : 1f;
		return new float[] {
				c00 * detSign, c10 * detSign, c20 * detSign,
				c01 * detSign, c11 * detSign, c21 * detSign,
				c02 * detSign, c12 * detSign, c22 * detSign
		};
	}

	private static void writeNormalized(final float[] dst, final int offset, final float nx, final float ny,
			final float nz) {
		final float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (len > 1e-12f && Float.isFinite(len)) {
			dst[offset] = nx / len;
			dst[offset + 1] = ny / len;
			dst[offset + 2] = nz / len;
		} else {
			dst[offset] = 0f;
			dst[offset + 1] = 0f;
			dst[offset + 2] = 1f;
		}
	}

	private static int clampByte(final float v) {
		return Math.clamp(Math.round(v), 0, 255);
	}
}
