/*******************************************************************************************************
 *
 * GamaObjFile.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.file;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.file;
import gama.annotations.test;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.pair.IPair;
import gama.api.utils.files.FileUtils;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Rotation3D;
import gama.dev.DEBUG;

/**
 * Class GamaObjFile.
 *
 * @author drogoul
 * @since 30 déc. 2013
 *
 */
@file (
		name = "obj",
		extensions = { "obj" },
		buffer_type = IType.LIST,
		buffer_content = IType.GEOMETRY,
		doc = @doc ("'.obj' files are files containing 3D geometries. The internal representation is a list of polygons"))
@test ("is_obj(\"features.obj\")")
@test ("is_obj(\"features.OBJ\")")
public class GamaObjFile extends Gama3DGeometryFile implements MeshSceneData.I3DAssetProvider {

	/** The set of vertex. */
	public final ArrayList<double[]> setOfVertex = new ArrayList<>();

	/** The set of vertex normals. */
	public final ArrayList<double[]> setOfVertexNormals = new ArrayList<>();

	/** The set of vertex textures. */
	public final ArrayList<double[]> setOfVertexTextures = new ArrayList<>();

	/** The faces. */
	public final ArrayList<int[]> faces = new ArrayList<>();

	/** The faces texs. */
	public final ArrayList<int[]> facesTexs = new ArrayList<>();

	/** The faces norms. */
	public final ArrayList<int[]> facesNorms = new ArrayList<>();

	/** The mat timings. */
	public final ArrayList<String[]> matTimings = new ArrayList<>();

	/** The materials. */
	public MtlLoader materials;

	/** The toppoint. */
	public double toppoint = 0f;

	/** The bottompoint. */
	public double bottompoint = 0f;

	/** The leftpoint. */
	public double leftpoint = 0f;

	/** The rightpoint. */
	public double rightpoint = 0f;

	/** The farpoint. */
	public double farpoint = 0f;

	/** The nearpoint. */
	public double nearpoint = 0f;

	/** Resolved path to the associated {@code .mtl} material library, if any. */
	public String mtlPath;

	/** Whether the caller supplied an explicit {@code .mtl} path rather than inferring one from the {@code .obj}. */
	private final boolean explicitMtlPath;

	/** Immutable material identifier component used in {@link #getDrawingCacheKey(IScope)} so {@code mtllib} discovery never mutates the cache key across frames. */
	private final String mtlCacheKey;

	/** Whether vertices are recentered to the 3D bounding-box centroid ({@code true} by default). */
	private final boolean centered;

	/** Set only after a complete parse; volatile so readers that see it also see the parsed lists. */
	volatile boolean loaded = false;
	private volatile long contentsRevision;
	private volatile MeshSceneData cachedSceneData;

	@Override
	public long getContentsRevision() { return contentsRevision; }

	/** Returns whether this OBJ file shifts its vertices to its 3D bounding-box centroid on load. */
	public boolean isCentered() { return centered; }

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file. Automatically loads the mtllib referenced inside the .obj file or a sibling .mtl file with the same base name.",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\");",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName) throws GamaRuntimeException {
		this(scope, pathName, (String) null, (IPair<Double, IPoint>) null, Boolean.TRUE);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file with optional centroid recentering (true by default; set to false to preserve the authored pivot and ground alignment).",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", false);",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final Boolean centered) throws GamaRuntimeException {
		this(scope, pathName, (String) null, (IPair<Double, IPoint>) null, centered);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file and applies an initial rotation expressed as a pair angle::axis.",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", 90.0::{-1,0,0});",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final IPair<Double, IPoint> initRotation)
			throws GamaRuntimeException {
		this(scope, pathName, (String) null, initRotation, Boolean.TRUE);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file with an initial rotation (angle::axis) and optional centroid recentering (true by default; false preserves the authored origin).",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", -90.0::{1,0,0}, false);",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final IPair<Double, IPoint> initRotation,
			final Boolean centered) throws GamaRuntimeException {
		this(scope, pathName, (String) null, initRotation, centered);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file using a specific .mtl material file.",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", \"file.mtl\");",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final String mtlPath) {
		this(scope, pathName, mtlPath, null, Boolean.TRUE);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file using a specific .mtl material file and an initial rotation (angle::axis).",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", \"file.mtl\", 90.0::{-1,0,0});",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final String mtlPath,
			final IPair<Double, IPoint> initRotation) {
		this(scope, pathName, mtlPath, initRotation, Boolean.TRUE);
	}

	@doc (
			value = "Reads a Wavefront .obj 3D mesh file using a specific .mtl material file, an initial rotation (angle::axis), and optional centroid recentering (true by default).",
			examples = { @example (
					value = "obj_file f <- obj_file(\"file.obj\", \"file.mtl\", -90.0::{1,0,0}, false);",
					isExecutable = false) })
	public GamaObjFile(final IScope scope, final String pathName, final String mtlPath,
			final IPair<Double, IPoint> initRotation, final Boolean centered) {
		super(scope, pathName, initRotation);
		this.centered = centered == null || centered.booleanValue();
		this.explicitMtlPath = mtlPath != null;
		if (this.explicitMtlPath) {
			this.mtlPath = FileUtils.constructAbsoluteFilePath(scope, mtlPath, false);
			this.mtlCacheKey = this.mtlPath;
		} else {
			this.mtlPath = inferDefaultMtlPath(getPath(scope));
			this.mtlCacheKey = "";
		}
	}

	private static String inferDefaultMtlPath(final String objAbsPath) {
		if (objAbsPath == null) return null;
		if (objAbsPath.length() >= 4 && objAbsPath.regionMatches(true, objAbsPath.length() - 4, ".obj", 0, 4)) {
			return objAbsPath.substring(0, objAbsPath.length() - 4) + ".mtl";
		}
		return objAbsPath + ".mtl";
	}

	@Override
	public String getDrawingCacheKey(final IScope scope) {
		// NUL cannot occur in file paths, so distinct OBJ/MTL/centering combinations cannot collide.
		return getPath(scope) + '\0' + mtlCacheKey + '\0' + (centered ? '1' : '0');
	}

	/**
	 * Shifts all loaded vertices so the 3D bounding-box centroid sits at {@code (0, 0, 0)}.
	 */
	private void centerit() {
		final double xshift = (rightpoint - leftpoint) / 2.0d;
		final double yshift = (toppoint - bottompoint) / 2.0d;
		final double zshift = (nearpoint - farpoint) / 2.0d;
		for (int i = 0; i < setOfVertex.size(); i++) {
			final double[] coords = new double[4];
			coords[0] = setOfVertex.get(i)[0] - leftpoint - xshift;
			coords[1] = setOfVertex.get(i)[1] - bottompoint - yshift;
			coords[2] = setOfVertex.get(i)[2] - farpoint - zshift;
			setOfVertex.set(i, coords);
		}
	}

	public synchronized void loadObject(final IScope scope, final boolean forDrawing) {
		if (loaded) return;
		final File objDiskFile = getFile(scope);
		try (BufferedReader br = new BufferedReader(new FileReader(objDiskFile))) {
			loadObject(br, objDiskFile.getParentFile());
		} catch (final IOException | IllegalArgumentException e) {
			clearParsedData();
			throw GamaRuntimeException.create(e, scope);
		}
	}

	public synchronized void loadObject(final BufferedReader br) throws IOException {
		loadObject(br, null);
	}

	private synchronized void loadObject(final BufferedReader br, final File objParentDir) throws IOException {
		if (loaded) return;
		int facecounter = 0;
		boolean firstpass = true;
		boolean sawMtllib = false;
		String newline;
		while ((newline = br.readLine()) != null) {
			if (!newline.isEmpty()) {
				newline = newline.trim();
				if (newline.isEmpty() || newline.charAt(0) == '#') continue;
				final int comment = newline.indexOf('#');
				if (comment >= 0) {
					newline = newline.substring(0, comment).trim();
					if (newline.isEmpty()) continue;
				}

				if (hasDirective(newline, "v")) {
					newline = newline.substring(2);
					final StringTokenizer st = new StringTokenizer(newline);
					final double[] coords = new double[Math.max(3, st.countTokens())];
					for (int i = 0; st.hasMoreTokens(); i++) { coords[i] = Double.parseDouble(st.nextToken()); }

					if (firstpass) {
						rightpoint = coords[0];
						leftpoint = coords[0];
						toppoint = coords[1];
						bottompoint = coords[1];
						nearpoint = coords[2];
						farpoint = coords[2];
						firstpass = false;
					}
					if (coords[0] > rightpoint) { rightpoint = coords[0]; }
					if (coords[0] < leftpoint) { leftpoint = coords[0]; }
					if (coords[1] > toppoint) { toppoint = coords[1]; }
					if (coords[1] < bottompoint) { bottompoint = coords[1]; }
					if (coords[2] > nearpoint) { nearpoint = coords[2]; }
					if (coords[2] < farpoint) { farpoint = coords[2]; }
					setOfVertex.add(coords);
				} else if (hasDirective(newline, "vt")) {
					final double[] coords = new double[4];
					newline = newline.substring(3);
					final StringTokenizer st = new StringTokenizer(newline);
					for (int i = 0; st.hasMoreTokens() && i < 4; i++) { coords[i] = Double.parseDouble(st.nextToken()); }
					setOfVertexTextures.add(coords);
				} else if (hasDirective(newline, "vn")) {
					final double[] coords = new double[4];
					newline = newline.substring(3);
					final StringTokenizer st = new StringTokenizer(newline);
					for (int i = 0; st.hasMoreTokens() && i < 4; i++) { coords[i] = Double.parseDouble(st.nextToken()); }
					setOfVertexNormals.add(coords);
				} else if (hasDirective(newline, "f")) {
					facecounter++;
					newline = newline.substring(2);
					final StringTokenizer st = new StringTokenizer(newline);
					final int count = st.countTokens();
					final int[] v = new int[count];
					final int[] vt = new int[count];
					final int[] vn = new int[count];
					for (int i = 0; i < count; i++) {
						final String token = st.nextToken();
						final int firstSlash = token.indexOf('/');
						final int secondSlash = firstSlash < 0 ? -1 : token.indexOf('/', firstSlash + 1);
						v[i] = resolveIndex(
								Integer.parseInt(token, 0, firstSlash < 0 ? token.length() : firstSlash, 10),
								setOfVertex.size());
						if (firstSlash >= 0) {
							final int end = secondSlash < 0 ? token.length() : secondSlash;
							if (end > firstSlash + 1) {
								vt[i] = resolveIndex(Integer.parseInt(token, firstSlash + 1, end, 10),
										setOfVertexTextures.size());
							}
							if (secondSlash >= 0 && secondSlash + 1 < token.length()) {
								vn[i] = resolveIndex(Integer.parseInt(token, secondSlash + 1, token.length(), 10),
										setOfVertexNormals.size());
							}
						}
					}
					faces.add(v);
					facesTexs.add(vt);
					facesNorms.add(vn);
				} else if (hasDirective(newline, "mtllib")) {
					sawMtllib = true;
					final String declaredMtl = newline.substring(6).trim().replace('\\', '/');
					if (!explicitMtlPath && !declaredMtl.isEmpty() && objParentDir != null) {
						final File candidate = new File(objParentDir, declaredMtl);
						if (candidate.isFile()) {
							this.mtlPath = candidate.getAbsolutePath();
						}
					}
					if (mtlPath != null) { loadMaterials(true); }
				} else if (hasDirective(newline, "usemtl")) {
					final String matName = newline.substring(6).trim();
					if (!matName.isEmpty()) {
						matTimings.add(new String[] { matName, Integer.toString(facecounter) });
					}
				}
			}
		}
		// Honor an explicit mtlPath (or an existing sibling <basename>.mtl when usemtl is present) even if the .obj
		// omitted the mtllib header line.
		if (!sawMtllib && materials == null && mtlPath != null) {
			if (explicitMtlPath) {
				loadMaterials(true);
			} else if (!matTimings.isEmpty() && new File(mtlPath).isFile()) {
				loadMaterials(false);
			}
		}
		if (centered) { centerit(); }
		loaded = true;
	}

	private static int resolveIndex(final int index, final int size) {
		if (index == 0 || index < -size) throw new IllegalArgumentException("Invalid OBJ index: " + index);
		return index < 0 ? size + index + 1 : index;
	}

	private static boolean hasDirective(final String line, final String directive) {
		return line.startsWith(directive) && line.length() > directive.length()
				&& Character.isWhitespace(line.charAt(directive.length()));
	}

	@Override
	public IEnvelope computeEnvelope(final IScope scope) {
		if (envelope == null) {
			loadObject(scope, false);
			if (centered) {
				final double hw = (rightpoint - leftpoint) * 0.5d;
				final double hh = (toppoint - bottompoint) * 0.5d;
				final double hd = (nearpoint - farpoint) * 0.5d;
				envelope = GamaEnvelopeFactory.of(-hw, hw, -hh, hh, -hd, hd);
			} else {
				envelope = GamaEnvelopeFactory.of(leftpoint, rightpoint, bottompoint, toppoint, farpoint, nearpoint);
			}
			if (initRotation != null && initRotation.getAngle() != 0.0) { envelope = envelope.rotate(initRotation); }
		}
		return envelope;
	}

	@Override
	public void setInitRotation(final AxisAngle rotation) {
		super.setInitRotation(rotation);
		envelope = null;
	}

	@Override
	protected void fillBuffer(final IScope scope) throws GamaRuntimeException {
		if (getBuffer() != null) return;
		loadObject(scope, false);
		final IList<IShape> result = GamaListFactory.create(Types.GEOMETRY);
		final IList<IShape> vertices = GamaListFactory.create(Types.POINT);
		// Rotate vertices rigidly around the mesh origin (0, 0, 0) in OpenGL asset space before negating Y, matching
		// GL4Graphics.applyAssetRotation rather than spinning each face around its own centroid.
		final Rotation3D rot =
				(initRotation != null && initRotation.getAngle() != 0.0) ? new Rotation3D(initRotation) : null;
		for (final double[] coords : setOfVertex) {
			final IPoint pt = GamaPointFactory.create(coords[0], coords[1], coords[2]);
			if (rot != null) { rot.applyTo(pt); }
			pt.setY(-pt.getY());
			vertices.add(pt);
		}
		for (final int[] vertexRefs : faces) {
			final IList<IShape> face = GamaListFactory.<IShape> create(Types.POINT);
			for (final int vertex : vertexRefs) {
				face.add(vertices.get(vertex - 1));
			}
			result.add(GamaShapeFactory.buildPolygon(face));
		}
		setBuffer(result);
	}

	@Override
	public synchronized MeshSceneData getMeshSceneData(final IScope scope) {
		MeshSceneData existing = cachedSceneData;
		if (existing != null) return existing;
		loadObject(scope, true);
		existing = buildObjSceneData();
		cachedSceneData = existing;
		return existing;
	}

	private record ObjCornerKey(int posIdx, int normIdx, int texIdx) {}

	private static final class ObjSliceAcc {
		final MeshSceneData.MaterialSlice material;
		final Map<ObjCornerKey, Integer> vertexMap = new HashMap<>();
		float[] positions = new float[192];
		float[] normals = new float[192];
		float[] uvs = new float[128];
		int vertexCount;
		int[] indices = new int[192];
		int indexCount;

		ObjSliceAcc(final MeshSceneData.MaterialSlice material) {
			this.material = material;
		}

		int addCorner(final int posIdx, final int normIdx, final int texIdx, final float x, final float y,
				final float z, final float nx, final float ny, final float nz, final float u, final float v) {
			final ObjCornerKey key = new ObjCornerKey(posIdx, normIdx, texIdx);
			final Integer found = vertexMap.get(key);
			if (found != null) return found.intValue();
			if (vertexCount * 3 + 3 > positions.length) {
				positions = Arrays.copyOf(positions, positions.length * 2);
				normals = Arrays.copyOf(normals, normals.length * 2);
				uvs = Arrays.copyOf(uvs, uvs.length * 2);
			}
			final int idx = vertexCount++;
			final int p3 = idx * 3;
			positions[p3] = x;
			positions[p3 + 1] = y;
			positions[p3 + 2] = z;
			normals[p3] = nx;
			normals[p3 + 1] = ny;
			normals[p3 + 2] = nz;
			final int p2 = idx * 2;
			uvs[p2] = u;
			uvs[p2 + 1] = v;
			vertexMap.put(key, idx);
			return idx;
		}

		void addTriangle(final int i0, final int i1, final int i2) {
			if (indexCount + 3 > indices.length) {
				indices = Arrays.copyOf(indices, indices.length * 2);
			}
			indices[indexCount++] = i0;
			indices[indexCount++] = i1;
			indices[indexCount++] = i2;
		}

		MeshSceneData.PrimitiveSlice build() {
			return new MeshSceneData.PrimitiveSlice(material, Arrays.copyOf(positions, vertexCount * 3),
					Arrays.copyOf(normals, vertexCount * 3), Arrays.copyOf(uvs, vertexCount * 2), null,
					Arrays.copyOf(indices, indexCount));
		}
	}

	private MeshSceneData buildObjSceneData() {
		final Map<String, ObjSliceAcc> groups = new LinkedHashMap<>();
		final int totalMats = matTimings.size();
		int matIdx = 0;
		int nextMatFace = -1;
		String nextMatName = null;
		String currentMatName = null;

		if (totalMats > 0 && materials != null) {
			final String[] timing = matTimings.get(0);
			nextMatName = timing[0];
			nextMatFace = Integer.parseInt(timing[1]);
		}

		final int faceCount = faces.size();
		for (int faceIndex = 0; faceIndex < faceCount; faceIndex++) {
			while (faceIndex == nextMatFace) {
				currentMatName = nextMatName;
				matIdx++;
				if (matIdx < totalMats) {
					final String[] timing = matTimings.get(matIdx);
					nextMatName = timing[0];
					nextMatFace = Integer.parseInt(timing[1]);
				} else {
					nextMatFace = -1;
				}
			}

			final int[] faceVerts = faces.get(faceIndex);
			if (faceVerts.length < 3) continue;
			final int[] faceNorms = facesNorms.get(faceIndex);
			final int[] faceTexs = facesTexs.get(faceIndex);

			final ObjSliceAcc acc = groups.computeIfAbsent(currentMatName, this::createMaterialAccumulator);

			boolean allHaveNormals = true;
			for (int w = 0; w < faceVerts.length; w++) {
				if (faceVerts[w] == 0 || faceNorms[w] == 0) {
					allHaveNormals = false;
					break;
				}
			}

			float flatNx = 0f;
			float flatNy = 0f;
			float flatNz = 1f;
			if (!allHaveNormals) {
				final double[] n = computeFaceNormal(faceVerts);
				flatNx = (float) n[0];
				flatNy = (float) n[1];
				flatNz = (float) n[2];
			}

			final int firstVert = emitCorner(acc, faceIndex, faceVerts[0], faceNorms[0], faceTexs[0], allHaveNormals,
					flatNx, flatNy, flatNz);
			if (firstVert < 0) continue;

			for (int k = 1; k < faceVerts.length - 1; k++) {
				final int v1 = emitCorner(acc, faceIndex, faceVerts[k], faceNorms[k], faceTexs[k], allHaveNormals,
						flatNx, flatNy, flatNz);
				final int v2 = emitCorner(acc, faceIndex, faceVerts[k + 1], faceNorms[k + 1], faceTexs[k + 1],
						allHaveNormals, flatNx, flatNy, flatNz);
				if (v1 >= 0 && v2 >= 0) { acc.addTriangle(firstVert, v1, v2); }
			}
		}

		final List<MeshSceneData.PrimitiveSlice> slices = new ArrayList<>(groups.size());
		for (final ObjSliceAcc acc : groups.values()) {
			if (acc.indexCount > 0) { slices.add(acc.build()); }
		}
		final MeshSceneData.NodePart part = new MeshSceneData.NodePart(
				slices.toArray(MeshSceneData.PrimitiveSlice[]::new), MeshSceneData.IDENTITY_MAT4);
		final boolean hasMats = materials != null && !matTimings.isEmpty();
		return new MeshSceneData(new MeshSceneData.NodePart[] { part }, null, null, 0d, hasMats);
	}

	private ObjSliceAcc createMaterialAccumulator(final String matName) {
		if (matName == null || materials == null) return new ObjSliceAcc(MeshSceneData.MaterialSlice.DEFAULT_WHITE);
		final float[] kd = materials.getKd(matName);
		final float alpha = materials.getd(matName);
		final float[] ke = materials.getKe(matName);
		String resolvedTexPath = null;
		final String map = materials.getPreferredTextureMap(matName);
		if (map != null && mtlPath != null) {
			final File mtlFile = new File(mtlPath);
			final File parent = mtlFile.getParentFile();
			final File candidate = parent != null ? new File(parent, map) : new File(map);
			if (candidate.isFile()) { resolvedTexPath = candidate.getAbsolutePath(); }
		}
		final MeshSceneData.MaterialSlice mat = new MeshSceneData.MaterialSlice(kd[0], kd[1], kd[2], alpha, ke[0],
				ke[1], ke[2], null, resolvedTexPath, resolvedTexPath);
		return new ObjSliceAcc(mat);
	}

	private int emitCorner(final ObjSliceAcc acc, final int faceIndex, final int posIdx, final int normIdx,
			final int texIdx, final boolean useVertexNormal, final float flatNx, final float flatNy,
			final float flatNz) {
		if (posIdx <= 0 || posIdx > setOfVertex.size()) return -1;
		final double[] pos = setOfVertex.get(posIdx - 1);
		final float nx, ny, nz;
		final int dedupNormIdx;
		if (useVertexNormal && normIdx > 0 && normIdx <= setOfVertexNormals.size()) {
			final double[] norm = setOfVertexNormals.get(normIdx - 1);
			nx = (float) norm[0];
			ny = (float) norm[1];
			nz = (float) norm[2];
			dedupNormIdx = normIdx;
		} else {
			nx = flatNx;
			ny = flatNy;
			nz = flatNz;
			dedupNormIdx = -faceIndex - 1;
		}
		float u = 0f;
		float v = 0f;
		if (texIdx > 0 && texIdx <= setOfVertexTextures.size()) {
			final double[] tex = setOfVertexTextures.get(texIdx - 1);
			u = (float) tex[0];
			double tv = tex[1];
			// Wavefront OBJ vt uses bottom-left origin; flip V to top-left row order for OpenGL texture uploads.
			tv = (tv <= 1d && tv >= 0d) ? 1d - tv : Math.abs(tv);
			v = (float) tv;
		}
		return acc.addCorner(posIdx, dedupNormIdx, texIdx, (float) pos[0], (float) pos[1], (float) pos[2], nx, ny, nz,
				u, v);
	}

	private double[] computeFaceNormal(final int[] faceVerts) {
		int valid0 = -1, valid1 = -1, valid2 = -1;
		for (final int idx : faceVerts) {
			if (idx <= 0 || idx > setOfVertex.size()) continue;
			if (valid0 < 0) {
				valid0 = idx - 1;
			} else if (valid1 < 0) {
				valid1 = idx - 1;
			} else {
				valid2 = idx - 1;
				break;
			}
		}
		if (valid2 < 0) return new double[] { 0d, 0d, 1d };
		final double[] p0 = setOfVertex.get(valid0);
		final double[] p1 = setOfVertex.get(valid1);
		final double[] p2 = setOfVertex.get(valid2);
		final double e1x = p1[0] - p0[0], e1y = p1[1] - p0[1], e1z = p1[2] - p0[2];
		final double e2x = p2[0] - p0[0], e2y = p2[1] - p0[1], e2z = p2[2] - p0[2];
		final double nx = e1y * e2z - e1z * e2y;
		final double ny = e1z * e2x - e1x * e2z;
		final double nz = e1x * e2y - e1y * e2x;
		final double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
		if (len <= 1e-12 || !Double.isFinite(len)) return new double[] { 0d, 0d, 1d };
		return new double[] { nx / len, ny / len, nz / len };
	}

	@Override
	public void invalidateContents() {
		super.invalidateContents();
		clearParsedData();
		contentsRevision++;
	}

	private synchronized void clearParsedData() {
		setOfVertex.clear();
		setOfVertexNormals.clear();
		setOfVertexTextures.clear();
		faces.clear();
		facesTexs.clear();
		facesNorms.clear();
		matTimings.clear();
		materials = null;
		envelope = null;
		cachedSceneData = null;
		loaded = false;
		toppoint = bottompoint = leftpoint = rightpoint = farpoint = nearpoint = 0;
	}

	@Override
	public IList<String> getAttributes(final IScope scope) {
		return GamaListFactory.create();
	}

	private void loadMaterials(final boolean warnOnMissing) {
		final String refm = mtlPath;
		if (refm == null) return;
		try (FileReader frm = new FileReader(refm); BufferedReader brm = new BufferedReader(frm)) {
			materials = new MtlLoader(brm, mtlPath);
		} catch (final IOException e) {
			if (warnOnMissing) { DEBUG.ERR("Could not open file: " + refm); }
			materials = null;
		}
	}

}
