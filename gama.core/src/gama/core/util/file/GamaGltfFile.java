/*******************************************************************************************************
 *
 * GamaGltfFile.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.file;

import java.io.IOException;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.file;
import gama.annotations.test;
import gama.annotations.support.IConcept;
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
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Rotation3D;

/**
 * GAML 3D file type for Khronos glTF 2.0 assets ({@code .glb} binary bundles and {@code .gltf} JSON scenes).
 *
 * <p>
 * Automatically converts glTF's standard Y-up right-handed coordinates into GAMA's Z-up space, centering XY around
 * {@code (0, 0)} and resting the asset's base on {@code z = 0} by default (or centering all three axes when
 * {@code centered = true}). Supports PBR base-color/emissive factors, embedded PNG/JPEG textures, rigid node
 * animations, and pre-baked skeletal/morph animation loops on OpenGL4 displays.
 * </p>
 */
@file (
		name = "gltf",
		extensions = { "glb", "gltf" },
		buffer_type = IType.LIST,
		buffer_content = IType.GEOMETRY,
		buffer_index = IType.INT,
		concept = { IConcept.FILE, IConcept.THREED },
		doc = @doc ("glTF 2.0 3D model files (.glb binary and .gltf JSON), supporting materials, embedded textures, node hierarchies, and animations"))
@test ("is_gltf(\"vehicle.glb\")")
@test ("is_gltf(\"scene.gltf\")")
public class GamaGltfFile extends Gama3DGeometryFile implements MeshSceneData.I3DAssetProvider {

	/** Whether Z is centered at 0 ({@code true}) instead of resting the asset's base on {@code z = 0} ({@code false}). */
	private final boolean centered;

	private volatile GltfLoader.LoadedGltf loadedData;
	private volatile long contentsRevision;

	@doc (
			value = "Reads a glTF 2.0 (.glb or .gltf) 3D model file, automatically converting glTF Y-up coordinates to GAMA Z-up and resting the model's base on z = 0.",
			examples = { @example (
					value = "gltf_file car_mesh <- gltf_file(\"../includes/sedan.glb\");",
					isExecutable = false) })
	public GamaGltfFile(final IScope scope, final String pathName) throws GamaRuntimeException {
		this(scope, pathName, null, Boolean.FALSE);
	}

	@doc (
			value = "Reads a glTF 2.0 (.glb or .gltf) 3D model file with optional 3D centroid recentering (false by default so the base rests on z = 0; true centers X, Y, and Z at 0).",
			examples = { @example (
					value = "gltf_file mesh <- gltf_file(\"../includes/prop.glb\", true);",
					isExecutable = false) })
	public GamaGltfFile(final IScope scope, final String pathName, final Boolean centered) throws GamaRuntimeException {
		this(scope, pathName, null, centered);
	}

	@doc (
			value = "Reads a glTF 2.0 (.glb or .gltf) 3D model file and applies an additional initial rotation expressed as a pair angle::axis.",
			examples = { @example (
					value = "gltf_file car_mesh <- gltf_file(\"../includes/sedan.glb\", 90.0::{0,0,1});",
					isExecutable = false) })
	public GamaGltfFile(final IScope scope, final String pathName, final IPair<Double, IPoint> initRotation)
			throws GamaRuntimeException {
		this(scope, pathName, initRotation, Boolean.FALSE);
	}

	@doc (
			value = "Reads a glTF 2.0 (.glb or .gltf) 3D model file with an initial rotation (angle::axis) and optional 3D centroid recentering (false by default).",
			examples = { @example (
					value = "gltf_file mesh <- gltf_file(\"../includes/prop.glb\", 90.0::{0,0,1}, true);",
					isExecutable = false) })
	public GamaGltfFile(final IScope scope, final String pathName, final IPair<Double, IPoint> initRotation,
			final Boolean centered) throws GamaRuntimeException {
		super(scope, pathName, initRotation);
		this.centered = centered != null && centered.booleanValue();
	}

	@Override
	public long getContentsRevision() { return contentsRevision; }

	/** Returns whether this glTF asset centers its Z bounds around 0 instead of resting on {@code z = 0}. */
	public boolean isCentered() { return centered; }

	@Override
	public String getDrawingCacheKey(final IScope scope) {
		return getPath(scope) + "\0gltf\0" + (centered ? '1' : '0');
	}

	private synchronized GltfLoader.LoadedGltf ensureLoaded(final IScope scope) {
		GltfLoader.LoadedGltf existing = loadedData;
		if (existing != null) return existing;
		try {
			existing = GltfLoader.load(getFile(scope), centered);
			loadedData = existing;
			return existing;
		} catch (final IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
			loadedData = null;
			throw GamaRuntimeException.create(e, scope);
		}
	}

	@Override
	public MeshSceneData getMeshSceneData(final IScope scope) {
		return ensureLoaded(scope).scene();
	}

	@Override
	public IEnvelope computeEnvelope(final IScope scope) {
		if (envelope == null) {
			final GltfLoader.LoadedGltf data = ensureLoaded(scope);
			envelope = GamaEnvelopeFactory.of(data.minX(), data.maxX(), data.minY(), data.maxY(), data.minZ(),
					data.maxZ());
			if (initRotation != null && initRotation.getAngle() != 0.0) {
				envelope = envelope.rotate(initRotation);
			}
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
		final MeshSceneData scene = ensureLoaded(scope).scene();
		final IList<IShape> faces = GamaListFactory.create(Types.GEOMETRY);
		final Rotation3D rot =
				(initRotation != null && initRotation.getAngle() != 0.0) ? new Rotation3D(initRotation) : null;

		for (final MeshSceneData.NodePart part : scene.parts()) {
			final float[] m = part.restTransformColMajor16() != null ? part.restTransformColMajor16()
					: MeshSceneData.IDENTITY_MAT4;
			for (final MeshSceneData.PrimitiveSlice prim : part.primitives()) {
				final float[] pos = prim.positions();
				final int[] idx = prim.indices();
				final int vCount = pos.length / 3;
				for (int t = 0; t + 2 < idx.length; t += 3) {
					final int i0 = idx[t], i1 = idx[t + 1], i2 = idx[t + 2];
					if (i0 < 0 || i0 >= vCount || i1 < 0 || i1 >= vCount || i2 < 0 || i2 >= vCount) continue;
					final IList<IShape> triPts = GamaListFactory.create(Types.POINT);
					triPts.add(toGamaPoint(pos, i0, m, rot));
					triPts.add(toGamaPoint(pos, i1, m, rot));
					triPts.add(toGamaPoint(pos, i2, m, rot));
					final IShape poly = GamaShapeFactory.buildPolygon(triPts);
					if (poly != null) { faces.add(poly); }
				}
			}
		}
		setBuffer(faces);
	}

	private static IPoint toGamaPoint(final float[] pos, final int vertIndex, final float[] m, final Rotation3D rot) {
		final float x = pos[vertIndex * 3], y = pos[vertIndex * 3 + 1], z = pos[vertIndex * 3 + 2];
		final double wx = m[0] * x + m[4] * y + m[8] * z + m[12];
		final double wy = m[1] * x + m[5] * y + m[9] * z + m[13];
		final double wz = m[2] * x + m[6] * y + m[10] * z + m[14];
		final IPoint pt = GamaPointFactory.create(wx, wy, wz);
		if (rot != null) { rot.applyTo(pt); }
		pt.setY(-pt.getY());
		return pt;
	}

	@Override
	public void invalidateContents() {
		super.invalidateContents();
		synchronized (this) {
			loadedData = null;
			envelope = null;
			contentsRevision++;
		}
	}

	@Override
	public IList<String> getAttributes(final IScope scope) {
		return GamaListFactory.create(Types.STRING);
	}
}
