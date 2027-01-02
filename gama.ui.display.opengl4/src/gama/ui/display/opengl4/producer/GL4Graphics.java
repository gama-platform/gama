/*******************************************************************************************************
 *
 * GL4Graphics.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.producer;

import java.awt.Font;
import java.awt.Point;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.runtime.GeneralSynchronizer;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.font.IFont;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.matrix.IField;
import gama.api.ui.displays.GeometryDrawing;
import gama.api.ui.displays.IAsset;
import gama.api.ui.displays.IChart;
import gama.api.ui.displays.IChartPainter;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.PixelDrawing;
import gama.api.ui.layers.ICameraDefinition;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.ILayer;
import gama.api.ui.layers.ILayerData;
import gama.api.ui.layers.ILightDefinition;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.utils.geometry.AxisAngle;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.ICoordinates;
import gama.api.utils.geometry.IEnvelope;
import gama.api.utils.geometry.Scaling3D;
import gama.api.utils.interfaces.IImageProvider;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.display.AbstractDisplayGraphics;
import gama.core.outputs.layers.AbstractLayer;
import gama.core.outputs.layers.FramedLayerData;
import gama.core.outputs.layers.LayerData;
import gama.core.outputs.layers.OverlayLayer;
import gama.core.outputs.layers.OverlayLayerData;
import gama.core.util.file.GamaGeometryFile;
import gama.gaml.statements.draw.TextDrawingAttributes;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.AssetUpload;
import gama.ui.display.opengl4.protocol.CameraSnapshot;
import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.Chart3DScene;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.protocol.LightState;
import gama.ui.display.opengl4.protocol.SceneDelta;
import gama.ui.display.opengl4.protocol.SceneMailbox;

/**
 * Low-allocation {@link IGraphics.ThreeD} producer that encodes GAMA layer drawing calls into pure-data
 * {@link SceneDelta} / {@link LayerPacket} updates published through a {@link SceneMailbox}.
 *
 * <p>
 * <b>Coordinate convention:</b> All emitted 3D positions, instance transforms, polyline endpoints, SDF2D centers, image
 * quad origins (top-left corner), text positions, light positions/directions, and world-layer offsets use OpenGL
 * right-handed Z-up coordinates with GAMA's Y axis negated ({@code (x, -y, z)}) and rotation angles negated about
 * {@code (ax, -ay, az)}. {@link LayerDescriptor#screenX()} / {@code screenY()} / {@code screenW()} / {@code screenH()}
 * stay in top-down logical pixels matching {@link ILayerData#getPositionInPixels()} and
 * {@link CameraSnapshot#project}.
 * </p>
 *
 * <p>
 * <b>Layer alpha contract:</b> This producer encodes <em>object-only</em> color and alpha in all {@link LayerPacket}
 * payloads (vertices, instances, polylines, SDF2D primitives, text commands, and {@link LayerPacket.ImageQuad} entries)
 * and never bakes {@link #getCurrentLayerAlpha()} into them. {@link LayerDescriptor#alpha()} (uploaded in
 * {@code LayerUBO.uLayerParams.x}) multiplies layer opacity <b>once</b> on the GPU. Per-primitive {@code transparent}
 * bucket flags therefore reflect only whether the object itself has {@code alpha < 255}; the GPU renderer also routes
 * any layer with {@code LayerDescriptor.alpha() < 1.0f} through the transparent pass.
 * </p>
 *
 * <p>
 * Zero OpenGL, JOGL, SWT, or legacy {@code gama.ui.display.opengl.*} dependencies exist in this class or package.
 * </p>
 */
public class GL4Graphics extends AbstractDisplayGraphics implements IGraphics.ThreeD {

	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final int MAX_LIGHTS = 16;
	private static final LightState[] EMPTY_LIGHTS = new LightState[0];
	private static final LayerPacket[] EMPTY_PACKETS = new LayerPacket[0];
	private static final int[] EMPTY_DELETED = new int[0];
	// Matches GamaCoordinateSequenceFactory.getKeystoneIdentity(): 0=BL, 1=TL, 2=TR, 3=BR.
	private static final float[] IDENTITY_KEYSTONE = { 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f };

	/** Pluggable encoder hook for arbitrary JTS geometries (installed by Task 7). */
	@FunctionalInterface
	public interface GeometryEncoder {
		void encode(GL4Graphics graphics, LayerBuilder builder, Geometry geometry, IDrawingAttributes attributes,
				int pickId);
	}

	/** Pluggable encoder hook for line primitives and polylines (installed by Task 9). */
	@FunctionalInterface
	public interface PolylineEncoder {
		void encodeLine(GL4Graphics graphics, LayerBuilder builder, double x0, double y0, double z0, double x1,
				double y1, double z1, IDrawingAttributes attributes, int pickId);
	}

	/** Pluggable encoder hook for height-fields and grids (installed by Task 10). */
	@FunctionalInterface
	public interface FieldEncoder {
		void encode(GL4Graphics graphics, LayerBuilder builder, IField field, IDrawingAttributes attributes,
				int pickId);
	}

	/** Pluggable encoder hook for 2D/3D text (installed by Task 11). */
	@FunctionalInterface
	public interface TextEncoder {
		void encode(GL4Graphics graphics, LayerBuilder builder, String text, IDrawingAttributes attributes, int pickId);
	}

	private final SceneMailbox mailbox;
	private final AssetRegistry assetRegistry;
	private final LayerBuilderPool builderPool;
	private final GL4Diagnostics diagnostics;

	private final ConcurrentHashMap<Integer, PickTable.Snapshot> pickTables = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<Integer, Long> layerRevisions = new ConcurrentHashMap<>();
	private final Set<Integer> invalidatedLayerIds = ConcurrentHashMap.newKeySet();
	private final Set<Integer> nativeChartLayerIds = ConcurrentHashMap.newKeySet();
	private final Map<Integer, gama.ui.display.opengl4.view.GL4Chart3DController.Chart3DRegion> activeChart3DRegions =
			new ConcurrentHashMap<>();
	private volatile gama.ui.display.opengl4.view.GL4Chart3DController chart3DController;

	/** Attaches the per-chart 3D manipulation controller so encoded 3D chart viewports register automatically. */
	public void setChart3DController(final gama.ui.display.opengl4.view.GL4Chart3DController controller) {
		this.chart3DController = controller;
	}

	/** Registers an active 3D chart sub-viewport on the current layer for interactive mouse orbit/zoom/pan. */
	void registerChart3DScene(final Chart3DScene scene) {
		if (currentBuilder == null || scene == null) return;
		currentBuilder.setChart3D(scene);
		final Point posPx = currentLayer != null && currentLayer.getData() != null
				? currentLayer.getData().getPositionInPixels() : null;
		final float sx = (posPx != null ? posPx.x : 0f) + scene.plotX();
		final float sy = (posPx != null ? posPx.y : 0f) + scene.plotY();
		activeChart3DRegions.put(currentLayerId, new gama.ui.display.opengl4.view.GL4Chart3DController.Chart3DRegion(
				currentLayerId, sx, sy, scene.plotW(), scene.plotH(), scene.isPie(), scene.pickCenters4(),
				scene.pickLabels()));
	}
	private final GL4ChartPainter chartPainter = new GL4ChartPainter(this);

	private final Object lifecycleLock = new Object();
	private final Map<ILayer, Integer> layerIds = new IdentityHashMap<>();
	private final AtomicInteger nextLayerId = new AtomicInteger(1);
	private final AtomicLong sequence = new AtomicLong();
	private final AtomicBoolean clearAllLayers = new AtomicBoolean(false);
	private final AtomicReference<GeneralSynchronizer> pendingSynchronizer = new AtomicReference<>();
	private Set<Integer> prevLayerIds = new HashSet<>();
	private boolean disposed;

	private final List<LayerPacket> pendingPackets = new ArrayList<>();
	private final Map<Integer, PickTable.Snapshot> pendingPickTables = new HashMap<>();
	private final Map<Integer, Long> pendingLayerRevisions = new HashMap<>();
	private final Matrix4f scratchModel = new Matrix4f();
	private final Matrix4f scratchNodeMat = new Matrix4f();
	private final Matrix4f scratchPartModel = new Matrix4f();
	private long lastAnimTickNanos;
	private double animTimeSeconds;
	private int lastAnimCycle = -1;
	private final Vector3f scratchV0 = new Vector3f();
	private final Vector3f scratchV1 = new Vector3f();
	private final float[] scratchRingX = new float[24];
	private final float[] scratchRingY = new float[24];
	private final float[] scratchRingZ = new float[24];

	/** Pure-data interactive overlay state supplied by the camera controller (rotation helper, keystone). */
	public record SurfaceOverlayState(boolean drawRotationHelper, float rotHelperX, float rotHelperY,
			float rotHelperZ, float rotHelperRadius, boolean keystoneHelperActive) {

		/** Default empty overlay state. */
		public static final SurfaceOverlayState NONE = new SurfaceOverlayState(false, 0f, 0f, 0f, 0f, false);
	}

	/**
	 * Sparse per-effect toolbar overrides merged on top of GAML {@code effects}/{@code camera}/{@code light} values.
	 * Any field left {@code null} follows GAML live, and any override automatically clears if GAML subsequently
	 * changes that effect (e.g. via an overlay control or preset).
	 */
	public record EffectOverrides(Boolean shadows, Float aoIntensity, Float bloomIntensity, Boolean oit,
			Boolean specular, Integer outlineRgba, Float fogDensity, Integer fogRgba, Boolean tonemap,
			Integer toonBands, Float rimIntensity, Integer rimRgba, Float vignette, Float dofStrength,
			Boolean hemisphere, Integer groundAmbientRgba) {

		/** Empty override set (every effect follows GAML / preferences). */
		public static final EffectOverrides EMPTY = new EffectOverrides(null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null);

		public boolean isEmpty() {
			return shadows == null && aoIntensity == null && bloomIntensity == null && oit == null && specular == null
					&& outlineRgba == null && fogDensity == null && fogRgba == null && tonemap == null
					&& toonBands == null && rimIntensity == null && rimRgba == null && vignette == null
					&& dofStrength == null && hemisphere == null && groundAmbientRgba == null;
		}

		public EffectOverrides withShadows(final Boolean v) {
			return new EffectOverrides(v, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity, fogRgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withAo(final Float v) {
			return new EffectOverrides(shadows, v, bloomIntensity, oit, specular, outlineRgba, fogDensity, fogRgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withBloom(final Float v) {
			return new EffectOverrides(shadows, aoIntensity, v, oit, specular, outlineRgba, fogDensity, fogRgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withOit(final Boolean v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, v, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere,
					groundAmbientRgba);
		}

		public EffectOverrides withSpecular(final Boolean v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, v, outlineRgba, fogDensity, fogRgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withOutlineRgba(final Integer v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, v, fogDensity, fogRgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withFog(final Float density, final Integer rgba) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, density, rgba,
					tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withTonemap(final Boolean v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, v, toonBands, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withToonBands(final Integer v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, v, rimIntensity, rimRgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withRim(final Float intensity, final Integer rgba) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, toonBands, intensity, rgba, vignette, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withVignette(final Float v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, toonBands, rimIntensity, rimRgba, v, dofStrength, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withDof(final Float v) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, v, hemisphere, groundAmbientRgba);
		}

		public EffectOverrides withHemisphere(final Boolean enabled, final Integer groundRgba) {
			return new EffectOverrides(shadows, aoIntensity, bloomIntensity, oit, specular, outlineRgba, fogDensity,
					fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, dofStrength, enabled, groundRgba);
		}
	}

	private volatile CameraSnapshot cameraSnapshot;
	private volatile EffectOverrides effectOverrides = EffectOverrides.EMPTY;
	private volatile EffectSettings lastGamlEffects;
	private volatile Supplier<SurfaceOverlayState> surfaceStateProvider;

	private volatile GeometryEncoder geometryEncoder;
	private volatile PolylineEncoder polylineEncoder;
	private volatile FieldEncoder fieldEncoder;
	private volatile TextEncoder textEncoder;

	private LayerBuilder currentBuilder;
	private int currentLayerId;
	private boolean currentTraceAppend;
	private boolean inFrame;
	private boolean inOverlay;
	private long encodeStartNanos;
	private IColor frameBackgroundOverride;
	private double frameWorldLayoutScale = Double.NaN;

	/** Creates a producer backed by fresh mailbox, asset registry, builder pool, and diagnostics instances. */
	public GL4Graphics() {
		this(new SceneMailbox(), new AssetRegistry(), new LayerBuilderPool(), new GL4Diagnostics());
	}

	/** Creates a producer connected to the supplied shared {@link SceneMailbox} and {@link GL4Diagnostics}. */
	public GL4Graphics(final SceneMailbox mailbox, final GL4Diagnostics diagnostics) {
		this(mailbox, new AssetRegistry(), new LayerBuilderPool(),
				diagnostics != null ? diagnostics : new GL4Diagnostics());
	}

	/** Creates a producer with explicit shared infrastructure instances. */
	public GL4Graphics(final SceneMailbox mailbox, final AssetRegistry assetRegistry,
			final LayerBuilderPool builderPool, final GL4Diagnostics diagnostics) {
		this.mailbox = mailbox != null ? mailbox : new SceneMailbox();
		this.assetRegistry = assetRegistry != null ? assetRegistry : new AssetRegistry();
		this.builderPool = builderPool != null ? builderPool : new LayerBuilderPool();
		this.diagnostics = diagnostics != null ? diagnostics : new GL4Diagnostics();
		this.geometryEncoder = new gama.ui.display.opengl4.producer.GeometryEncoder();
		this.polylineEncoder = new gama.ui.display.opengl4.producer.PolylineEncoder();
		this.fieldEncoder = new gama.ui.display.opengl4.producer.FieldEncoder();
		this.textEncoder = new gama.ui.display.opengl4.producer.TextEncoder();
	}

	// -------------------------------------------------------------------------
	// Shared accessors & pluggable encoder hooks
	// -------------------------------------------------------------------------

	/** Returns the mailbox receiving encoded {@link SceneDelta} frames. */
	public SceneMailbox getMailbox() { return mailbox; }

	/** Returns the producer-side asset decoder and ID registry. */
	public AssetRegistry getAssetRegistry() { return assetRegistry; }

	/** Returns the per-layer reusable builder pool. */
	public LayerBuilderPool getBuilderPool() { return builderPool; }

	/** Returns the diagnostics collector recording producer encode timing. */
	public GL4Diagnostics getDiagnostics() { return diagnostics; }

	/** Returns the active {@link LayerBuilder}, or {@code null} outside {@code beginDrawingLayer}..{@code endDrawingLayer}. */
	public LayerBuilder getCurrentBuilder() { return currentBuilder; }

	/** Returns the active layer handle, or {@code null} outside layer drawing. */
	public ILayer getCurrentLayer() { return currentLayer; }

	/** Returns whether drawing is currently inside an overlay pass. */
	public boolean isInOverlay() { return inOverlay; }

	/**
	 * Returns the current layer opacity multiplier in {@code [0, 1]}. Encoders must not bake this into
	 * {@link LayerPacket} colors/alphas; {@link LayerDescriptor#alpha()} applies it once on the GPU.
	 */
	public double getCurrentLayerAlpha() { return currentLayerAlpha; }

	/** Installs the pluggable geometry encoder (Task 7). */
	public void setGeometryEncoder(final GeometryEncoder encoder) { this.geometryEncoder = encoder; }

	/** Installs the pluggable polyline encoder (Task 9). */
	public void setPolylineEncoder(final PolylineEncoder encoder) { this.polylineEncoder = encoder; }

	/** Installs the pluggable field encoder (Task 10). */
	public void setFieldEncoder(final FieldEncoder encoder) { this.fieldEncoder = encoder; }

	/** Installs the pluggable text encoder (Task 11). */
	public void setTextEncoder(final TextEncoder encoder) { this.textEncoder = encoder; }

	/** Returns the active text encoder (used by {@link FieldEncoder} for cell value labels). */
	public TextEncoder getTextEncoder() { return textEncoder; }

	/** Clears all live toolbar overrides so every effect follows GAML facets and preferences. */
	public void clearEffectOverrides() {
		this.effectOverrides = EffectOverrides.EMPTY;
	}

	/** Updates sparse per-effect toolbar overrides without freezing unrelated GAML-driven effects. */
	public void updateEffectOverrides(final java.util.function.UnaryOperator<EffectOverrides> updater) {
		if (updater == null) {
			this.effectOverrides = EffectOverrides.EMPTY;
			return;
		}
		final EffectOverrides next = updater.apply(this.effectOverrides);
		this.effectOverrides = next != null ? next : EffectOverrides.EMPTY;
	}

	/** Returns the active {@link EffectSettings}, merging any active per-effect toolbar overrides onto GAML facets. */
	public EffectSettings getEffectSettings() { return resolveEffectSettings(data); }

	private EffectSettings resolveEffectSettings(final IDisplayData displayData) {
		final EffectSettings gaml = computeGamlEffectSettings(displayData);
		final EffectSettings prevGaml = lastGamlEffects;
		lastGamlEffects = gaml;

		EffectOverrides ov = effectOverrides;
		if (ov.isEmpty()) return gaml;

		// If GAML changed a specific effect since the last frame (e.g. via an overlay control or preset), clear
		// that effect's toolbar override automatically so model/overlay changes always take precedence cleanly.
		if (prevGaml != null && !prevGaml.equals(gaml)) {
			if (ov.shadows() != null && prevGaml.shadows() != gaml.shadows()) ov = ov.withShadows(null);
			if (ov.aoIntensity() != null && Float.compare(prevGaml.aoIntensity(), gaml.aoIntensity()) != 0) {
				ov = ov.withAo(null);
			}
			if (ov.bloomIntensity() != null && Float.compare(prevGaml.bloomIntensity(), gaml.bloomIntensity()) != 0) {
				ov = ov.withBloom(null);
			}
			if (ov.oit() != null && prevGaml.oit() != gaml.oit()) ov = ov.withOit(null);
			if (ov.specular() != null && prevGaml.specular() != gaml.specular()) ov = ov.withSpecular(null);
			if (ov.outlineRgba() != null && prevGaml.outlineRgba() != gaml.outlineRgba()) ov = ov.withOutlineRgba(null);
			if ((ov.fogDensity() != null || ov.fogRgba() != null)
					&& (Float.compare(prevGaml.fogDensity(), gaml.fogDensity()) != 0
							|| prevGaml.fogRgba() != gaml.fogRgba())) {
				ov = ov.withFog(null, null);
			}
			if (ov.tonemap() != null && prevGaml.tonemap() != gaml.tonemap()) ov = ov.withTonemap(null);
			if (ov.toonBands() != null && prevGaml.toonBands() != gaml.toonBands()) ov = ov.withToonBands(null);
			if ((ov.rimIntensity() != null || ov.rimRgba() != null)
					&& (Float.compare(prevGaml.rimIntensity(), gaml.rimIntensity()) != 0
							|| prevGaml.rimRgba() != gaml.rimRgba())) {
				ov = ov.withRim(null, null);
			}
			if (ov.vignette() != null && Float.compare(prevGaml.vignette(), gaml.vignette()) != 0) {
				ov = ov.withVignette(null);
			}
			if (ov.dofStrength() != null && Float.compare(prevGaml.dofStrength(), gaml.dofStrength()) != 0) {
				ov = ov.withDof(null);
			}
			if ((ov.hemisphere() != null || ov.groundAmbientRgba() != null)
					&& (prevGaml.hemisphere() != gaml.hemisphere()
							|| prevGaml.groundAmbientRgba() != gaml.groundAmbientRgba())) {
				ov = ov.withHemisphere(null, null);
			}
			effectOverrides = ov;
			if (ov.isEmpty()) return gaml;
		}

		return new EffectSettings(
				ov.shadows() != null ? ov.shadows() : gaml.shadows(),
				ov.aoIntensity() != null ? ov.aoIntensity() : gaml.aoIntensity(),
				ov.bloomIntensity() != null ? ov.bloomIntensity() : gaml.bloomIntensity(),
				ov.oit() != null ? ov.oit() : gaml.oit(),
				ov.specular() != null ? (ov.specular() ? Math.max(gaml.specularIntensity(), 1f) : 0f)
						: gaml.specularIntensity(),
				gaml.shadowResolution(),
				ov.outlineRgba() != null ? ov.outlineRgba() : gaml.outlineRgba(),
				gaml.outlineWidthPx(),
				ov.fogDensity() != null ? ov.fogDensity() : gaml.fogDensity(),
				ov.fogRgba() != null ? ov.fogRgba() : gaml.fogRgba(),
				ov.tonemap() != null ? ov.tonemap() : gaml.tonemap(),
				ov.toonBands() != null ? ov.toonBands() : gaml.toonBands(),
				ov.rimIntensity() != null ? ov.rimIntensity() : gaml.rimIntensity(),
				ov.rimRgba() != null ? ov.rimRgba() : gaml.rimRgba(),
				ov.vignette() != null ? ov.vignette() : gaml.vignette(),
				gaml.exposure(),
				ov.dofStrength() != null ? ov.dofStrength() : gaml.dofStrength(),
				ov.hemisphere() != null ? ov.hemisphere() : gaml.hemisphere(),
				ov.groundAmbientRgba() != null ? ov.groundAmbientRgba() : gaml.groundAmbientRgba());
	}

	private EffectSettings computeGamlEffectSettings(final IDisplayData displayData) {
		final Double lineWidthPref = GamaPreferences.Displays.CORE_LINE_WIDTH.getValue();
		final float outlineWidthPx = lineWidthPref != null && Double.isFinite(lineWidthPref)
				? (float) Math.clamp(lineWidthPref, 0.5d, 8d) : 1f;
		final int shadowRes = Math.clamp(GamaPreferences.Displays.OPENGL4_SHADOW_RES.getValue(), 256, 4096);
		if (displayData == null) {
			final float specular = Boolean.TRUE.equals(GamaPreferences.Displays.OPENGL4_SPECULAR.getValue()) ? 1f : 0f;
			return specular == 0f && shadowRes == EffectSettings.DEFAULT.shadowResolution()
					&& Math.abs(outlineWidthPx - 1f) < 1e-4f ? EffectSettings.DEFAULT
					: new EffectSettings(false, 0f, 0f, false, specular, shadowRes, 0, outlineWidthPx, 0f, 0, false, 0,
							0f, 0, 0f, 1f, 0f, false, EffectSettings.DEFAULT_GROUND_AMBIENT_RGBA);
		}
		final boolean shadows = displayData.isShadows();
		final float ao = (float) displayData.getAoIntensity();
		final float bloom = (float) displayData.getBloomIntensity();
		final boolean oit = displayData.isOit();
		final float specular = (float) Math.clamp(displayData.getSpecularIntensity(), 0d, 4d);
		final int outlineRgba = packColor(displayData.getOutlineColor(), 1d);
		final float fogDensity = (float) displayData.getFogDensity();
		final int fogRgba = packColor(displayData.getFogColor(), 1d);
		final boolean tonemap = displayData.isTonemap();
		final int toonBands = displayData.getToonBands();
		final float rimIntensity = (float) displayData.getRimIntensity();
		final int rimRgba = packColor(displayData.getRimColor(), 1d);
		final float vignette = (float) displayData.getVignette();

		final float exposure = (float) Math.clamp(displayData.getCameraExposure(), 0.1d, 8d);
		final float dofStrength = (float) Math.clamp(displayData.getCameraDof(), 0d, 4d);

		boolean hemisphere = false;
		int groundRgba = EffectSettings.DEFAULT_GROUND_AMBIENT_RGBA;
		if (displayData.getLights() != null) {
			final ILightDefinition ambientDef = displayData.getLights().get(ILightDefinition.ambient);
			if (ambientDef != null && ambientDef.isActive() && ambientDef.getGround() != null) {
				hemisphere = true;
				groundRgba = packColor(ambientDef.getGround(), 1d);
			}
		}

		if (!shadows && ao == 0f && bloom == 0f && !oit && specular == 0f && outlineRgba == 0 && fogDensity == 0f
				&& !tonemap && toonBands == 0 && rimIntensity == 0f && vignette == 0f && Math.abs(exposure - 1f) < 1e-4f
				&& dofStrength == 0f && !hemisphere && shadowRes == EffectSettings.DEFAULT.shadowResolution()
				&& Math.abs(outlineWidthPx - 1f) < 1e-4f) {
			return EffectSettings.DEFAULT;
		}
		return new EffectSettings(shadows, ao, bloom, oit, specular, shadowRes, outlineRgba, outlineWidthPx, fogDensity,
				fogRgba, tonemap, toonBands, rimIntensity, rimRgba, vignette, exposure, dofStrength, hemisphere,
				groundRgba);
	}

	/** Publishes an updated immutable camera snapshot from the GPU engine. */
	public void updateCameraSnapshot(final CameraSnapshot snapshot) { this.cameraSnapshot = snapshot; }

	/** Returns the most recently published {@link CameraSnapshot}, or {@code null} before the first GPU frame. */
	public CameraSnapshot getCameraSnapshot() { return cameraSnapshot; }

	/** Installs a supplier providing interactive rotation-helper and keystone-helper overlay state per frame. */
	public void setSurfaceStateProvider(final Supplier<SurfaceOverlayState> provider) {
		this.surfaceStateProvider = provider;
	}

	/**
	 * Resolves a picked {@code (layerId, localPickId)} pair to its target agent or grid/mesh species name, or
	 * {@code null} if non-pickable or unknown.
	 */
	public PickTable.PickTarget resolvePick(final int layerId, final int localPickId) {
		final PickTable.Snapshot snapshot = pickTables.get(layerId);
		return snapshot == null ? null : snapshot.resolve(localPickId);
	}

	/** Returns the immutable {@link PickTable.Snapshot} for {@code layerId}, or {@link PickTable.Snapshot#EMPTY}. */
	public PickTable.Snapshot getPickSnapshot(final int layerId) {
		return pickTables.getOrDefault(layerId, PickTable.Snapshot.EMPTY);
	}

	/** Returns the numeric layer ID assigned to {@code layer}. */
	public int layerIdOf(final ILayer layer) {
		synchronized (lifecycleLock) {
			return layerIds.computeIfAbsent(layer, _ -> nextLayerId.getAndIncrement());
		}
	}

	/** Resolves a numeric {@code layerId} back to its live {@link ILayer}, or {@code null} if unknown. */
	public ILayer resolveLayer(final int layerId) {
		if (layerId <= 0) return null;
		synchronized (lifecycleLock) {
			for (final Map.Entry<ILayer, Integer> entry : layerIds.entrySet()) {
				final Integer id = entry.getValue();
				if (id != null && id.intValue() == layerId) return entry.getKey();
			}
			return null;
		}
	}

	/** Records an explicit invalidation request for {@code layerId}. */
	public void markLayerInvalidated(final int layerId) {
		invalidatedLayerIds.add(layerId);
	}

	/** Consumes whether {@code layerId} was explicitly invalidated. */
	public boolean consumeLayerInvalidated(final int layerId) {
		return invalidatedLayerIds.remove(layerId);
	}

	/** Marks the display for a full layer/asset reset on the next published {@link SceneDelta}. */
	public void markReload() {
		synchronized (lifecycleLock) {
			clearAllLayers.set(true);
			assetRegistry.resetAll();
			pickTables.clear();
			layerRevisions.clear();
			invalidatedLayerIds.clear();
			nativeChartLayerIds.clear();
			prevLayerIds.clear();
			layerIds.clear();
			builderPool.clear();
		}
	}

	/** Sets the synchronizer to release once the next encoded frame is rendered or superseded. */
	public void setSynchronizer(final GeneralSynchronizer synchronizer) {
		final GeneralSynchronizer prev = pendingSynchronizer.getAndSet(synchronizer);
		if (prev != null && prev != synchronizer) {
			prev.release();
		}
	}

	/** Releases the pending synchronizer if the frame aborted before {@link #endDrawingLayers()}. */
	public void releaseUnclaimedSynchronizer(final GeneralSynchronizer expected) {
		final GeneralSynchronizer current = consumeCurrentSynchronizer();
		if (current != null) {
			current.release();
		} else if (expected != null && (surface == null || surface.isDisposed() || surface.getScope() == null
				|| surface.getScope().interrupted())) {
			expected.release();
		}
	}

	// -------------------------------------------------------------------------
	// IGraphics capability flags
	// -------------------------------------------------------------------------

	@Override
	public boolean retainsHiddenStaticLayers() { return true; }

	@Override
	public boolean supportsPrimitiveDrawing() { return true; }

	@Override
	public boolean supportsGeometryCommands() { return true; }

	@Override
	public boolean is2D() { return false; }

	// -------------------------------------------------------------------------
	// Frame and layer lifecycle
	// -------------------------------------------------------------------------

	@Override
	public void fillBackground(final IColor bgColor) {
		frameBackgroundOverride = bgColor;
	}

	@Override
	public boolean beginDrawingLayers() {
		if (isNotReadyToUpdate()) return false;
		synchronized (lifecycleLock) {
			if (disposed) return false;
			encodeStartNanos = System.nanoTime();
			updateAnimationClock(encodeStartNanos);
			inFrame = true;
			inOverlay = false;
			frameBackgroundOverride = null;
			// Snapshot the zoom-dependent layout scale once per frame so all layers in the same update see consistent
			// pixel dimensions even while smooth zoom advances on the animator thread.
			frameWorldLayoutScale = computeWorldLayoutScale();
			pendingPackets.clear();
			pendingPickTables.clear();
			pendingLayerRevisions.clear();
			assetRegistry.beginFrame();
			return true;
		}
	}

	@Override
	public void beginDrawingLayer(final ILayer layer) {
		currentBuilder = null;
		currentLayerId = 0;
		currentTraceAppend = false;
		super.beginDrawingLayer(layer);
		if (!inFrame || layer == null) return;
		final int id = layerIdOf(layer);
		final LayerBuilder builder = builderPool.acquire(id);
		boolean started = false;
		try {
			final ILayerData ld = layer.getData();
			builder.setSelectable(ld != null && Boolean.TRUE.equals(ld.isSelectable()));
			final boolean isScreenLayer = layer.isOverlay()
					|| (ld != null && ld.getCoordinates() == LayerCoordinates.SCREEN);
			builder.setPreserveDrawOrder(isScreenLayer);
			final Integer trace = ld == null ? null : ld.getTrace();
			final int traceCap = trace == null ? 0 : Math.max(0, trace);
			assetRegistry.beginLayer(id, traceCap);
			currentLayerId = id;
			currentBuilder = builder;
			currentTraceAppend = traceCap > 0;
			started = true;
		} finally {
			if (!started) {
				currentBuilder = null;
				currentLayerId = 0;
				currentTraceAppend = false;
				builderPool.release(id, builder);
			}
		}
	}

	@Override
	public void beginOverlay(final ILayer layer) {
		// AbstractLayer.draw already opens beginDrawingLayer/endDrawingLayer around OverlayLayer.privateDraw.
		inOverlay = true;
	}

	@Override
	public void endOverlay() {
		inOverlay = false;
	}

	@Override
	public void endDrawingLayer(final ILayer layer) {
		final LayerBuilder builder = currentBuilder;
		final int id = currentLayerId;
		final boolean appendTrace = currentTraceAppend;
		currentBuilder = null;
		currentLayerId = 0;
		currentTraceAppend = false;
		boolean committed = false;
		try {
			if (builder != null) {
				final PickTable.Snapshot snapshot = builder.getPickTable().snapshot();
				final long rev = pendingLayerRevisions.getOrDefault(id, layerRevisions.getOrDefault(id, 0L)) + 1L;
				final LayerPacket packet = builder.buildPacket(id, rev, appendTrace,
						() -> builderPool.release(id, builder));
				assetRegistry.endLayer(id);
				pendingPickTables.put(id, snapshot);
				pendingLayerRevisions.put(id, rev);
				pendingPackets.add(packet);
				committed = true;
			}
		} finally {
			if (builder != null && !committed) {
				assetRegistry.abortLayer(id);
				builderPool.release(id, builder);
			}
			super.endDrawingLayer(layer);
		}
	}

	@Override
	public void endDrawingLayers() {
		if (!inFrame) return;
		inFrame = false;
		inOverlay = false;
		final GeneralSynchronizer sync = consumeCurrentSynchronizer();
		final Runnable onRendered = sync == null ? null : sync::release;
		LayerPacket[] builtPackets = null;
		boolean published = false;
		try {
			// Build descriptors before draining uploads or mutating live pickTables/revisions so failures stay clean.
			final Set<Integer> currLayerIds = new HashSet<>();
			final LayerDescriptor[] layers = buildLayerDescriptors(currLayerIds);
			final FrameDescriptor frame = buildFrameDescriptor();
			activeChart3DRegions.keySet().removeIf(id -> !currLayerIds.contains(id));
			final var c3dCtrl = chart3DController;
			if (c3dCtrl != null) {
				c3dCtrl.updateRegions(activeChart3DRegions);
			}

			synchronized (lifecycleLock) {
				if (!disposed) {
					builtPackets = pendingPackets.isEmpty() ? EMPTY_PACKETS
							: pendingPackets.toArray(LayerPacket[]::new);
					final int[] deletedIds = computeDeletedLayerIdsLocked(currLayerIds);
					prevLayerIds = currLayerIds;
					if (!pendingPickTables.isEmpty()) {
						pickTables.putAll(pendingPickTables);
						pendingPickTables.clear();
					}
					if (!pendingLayerRevisions.isEmpty()) {
						for (final int id : pendingLayerRevisions.keySet()) {
							invalidatedLayerIds.remove(id);
						}
						layerRevisions.putAll(pendingLayerRevisions);
						pendingLayerRevisions.clear();
					}
					pendingPackets.clear();

					final AssetUpload[] assets = assetRegistry.drainPendingUploads();
					final boolean clearAll = clearAllLayers.getAndSet(false);
					final SceneDelta delta = new SceneDelta(sequence.incrementAndGet(), clearAll, deletedIds, frame,
							layers, builtPackets, assets, onRendered);
					mailbox.publish(delta);
					published = true;
				}
			}
			if (published) {
				diagnostics.recordEncodeNanos(System.nanoTime() - encodeStartNanos);
			}
		} finally {
			if (!published) {
				if (builtPackets != null) {
					for (final LayerPacket packet : builtPackets) {
						packet.release();
					}
				} else {
					for (final LayerPacket packet : pendingPackets) {
						packet.release();
					}
				}
				pendingPackets.clear();
				pendingPickTables.clear();
				pendingLayerRevisions.clear();
				if (onRendered != null) {
					onRendered.run();
				}
			}
			frameBackgroundOverride = null;
			frameWorldLayoutScale = Double.NaN;
		}
	}

	@Override
	public void dispose() {
		final GeneralSynchronizer sync;
		final List<LayerPacket> toRelease;
		synchronized (lifecycleLock) {
			disposed = true;
			sync = consumeCurrentSynchronizer();
			toRelease = pendingPackets.isEmpty() ? List.of() : new ArrayList<>(pendingPackets);
			pendingPackets.clear();
			pendingPickTables.clear();
			pendingLayerRevisions.clear();
			mailbox.clear();
			assetRegistry.resetAll();
			pickTables.clear();
			layerRevisions.clear();
			invalidatedLayerIds.clear();
			nativeChartLayerIds.clear();
			prevLayerIds.clear();
			layerIds.clear();
			builderPool.clear();
			currentBuilder = null;
			currentLayerId = 0;
			currentTraceAppend = false;
			inFrame = false;
			inOverlay = false;
			frameBackgroundOverride = null;
			frameWorldLayoutScale = Double.NaN;
		}
		super.dispose();
		if (sync != null) {
			sync.release();
		}
		for (final LayerPacket packet : toRelease) {
			packet.release();
		}
	}

	// -------------------------------------------------------------------------
	// Drawing operations
	// -------------------------------------------------------------------------

	@Override
	public Rectangle2D drawPrimitive(final IShape.Type type, final double scale, final IPoint center,
			final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || attributes == null || type == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);

		final IPoint loc = attributes.getLocation() != null ? attributes.getLocation() : center;
		final double cx = loc != null ? loc.getX() : 0d;
		final double cy = loc != null ? loc.getY() : 0d;
		final double cz = loc != null ? loc.getZ() : 0d;
		final double depth = attributes.getDepth() != null ? attributes.getDepth() : 0d;
		final int texId = resolveAttributeTexture(attributes, 0, true);
		final int altTexId = resolveAttributeTexture(attributes, 1, true);
		final AxisAngle rot = attributes.getRotation();
		final boolean hasRotation = rot != null && rot.getAngle() != 0d;
		final boolean rotatedOutOfPlane = isRotatedOutOfPlane(rot);

		if (texId <= 0 && altTexId <= 0 && depth <= 0d
				&& (((type == IShape.Type.CIRCLE || type == IShape.Type.POINT) && !rotatedOutOfPlane)
						|| (type == IShape.Type.SQUARE && !hasRotation))) {
			final double halfExtent = type == IShape.Type.SQUARE ? scale * 0.5d : scale;
			emitSdf2D(builder, type == IShape.Type.CIRCLE || type == IShape.Type.POINT, cx, cy, cz, halfExtent,
					halfExtent, 0d, attributes, pickId);
			getPreparationDiagnostics().primitive();
			return rect;
		}

		final int meshId = builtInMeshFor(type);
		if (meshId == MeshLibrary.MESH_NONE) return null;
		final double szZ = switch (type) {
			case SPHERE, POINT -> scale;
			case CIRCLE, SQUARE, ROUNDED -> 1d;
			default -> depth > 0d ? depth : scale;
		};
		if (!attributes.isEmpty()) {
			emitBuiltInInstance(builder, meshId, texId, altTexId, cx, cy, cz, scale, scale, szZ, attributes, pickId);
		}
		final IColor effectiveBorder = attributes.isEmpty() && attributes.getBorder() == null ? attributes.getColor()
				: attributes.getBorder();
		if (effectiveBorder != null) {
			emitBuiltInWireframe(builder, type, cx, cy, cz, scale, scale, szZ, attributes, effectiveBorder, pickId);
		}
		getPreparationDiagnostics().primitive();
		return rect;
	}

	@Override
	public Rectangle2D drawRectanglePrimitive(final double width, final double height, final IPoint center,
			final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);

		final IPoint loc = attributes.getLocation() != null ? attributes.getLocation() : center;
		final double cx = loc != null ? loc.getX() : 0d;
		final double cy = loc != null ? loc.getY() : 0d;
		final double cz = loc != null ? loc.getZ() : 0d;
		final double depth = attributes.getDepth() != null ? attributes.getDepth() : 0d;
		final int texId = resolveAttributeTexture(attributes, 0, true);
		final int altTexId = resolveAttributeTexture(attributes, 1, true);
		final AxisAngle rot = attributes.getRotation();
		final boolean hasRotation = rot != null && rot.getAngle() != 0d;

		if (texId <= 0 && altTexId <= 0 && depth <= 0d && !hasRotation) {
			emitSdf2D(builder, false, cx, cy, cz, width * 0.5d, height * 0.5d, 0d, attributes, pickId);
			getPreparationDiagnostics().primitive();
			return rect;
		}

		if (!attributes.isEmpty()) {
			final int meshId = depth > 0d ? MeshLibrary.MESH_CUBE : MeshLibrary.MESH_SQUARE;
			emitBuiltInInstance(builder, meshId, texId, altTexId, cx, cy, cz, width, height, depth > 0d ? depth : 1d,
					attributes, pickId);
		}
		final IColor effectiveBorder = attributes.isEmpty() && attributes.getBorder() == null ? attributes.getColor()
				: attributes.getBorder();
		if (effectiveBorder != null) {
			emitBoxWireframe(builder, cx, cy, cz, width, height, depth, attributes, effectiveBorder, pickId);
		}
		getPreparationDiagnostics().primitive();
		return rect;
	}

	@Override
	public Rectangle2D drawLinePrimitive(final double x0, final double y0, final double z0, final double x1,
			final double y1, final double z1, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);

		final PolylineEncoder encoder = polylineEncoder;
		if (encoder != null) {
			encoder.encodeLine(this, builder, x0, y0, z0, x1, y1, z1, attributes, pickId);
			getPreparationDiagnostics().primitive();
			return rect;
		}

		final IColor color = attributes.getBorder() != null ? attributes.getBorder() : attributes.getColor();
		final int rgba = packColor(color, 1d);
		if (rgba == 0) return rect;
		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final float widthPx = attributes.getLineWidth() != null ? attributes.getLineWidth().floatValue() : 1f;
		builder.addPolylineSegment(transparent, false, (float) x0, (float) -y0, (float) z0, (float) x0, (float) -y0,
				(float) z0, (float) x1, (float) -y1, (float) z1, (float) x1, (float) -y1, (float) z1, rgba, widthPx,
				0f, gama.ui.display.opengl4.producer.PolylineEncoder.resolveCap(attributes),
				gama.ui.display.opengl4.producer.PolylineEncoder.resolveJoin(attributes),
				gama.ui.display.opengl4.producer.PolylineEncoder.resolveStyle(attributes), false, false, pickId);
		getPreparationDiagnostics().primitive();
		return rect;
	}

	@Override
	public Rectangle2D drawShape(final Geometry shape, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || shape == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);
		final GeometryEncoder encoder = geometryEncoder;
		if (encoder != null) {
			encoder.encode(this, builder, shape, attributes, pickId);
			return rect;
		}
		encodeFallbackGeometry(builder, shape, attributes, pickId);
		return rect;
	}

	@Override
	public Rectangle2D drawGeometry(final GeometryDrawing command, final IDrawingAttributes attributes) {
		if (command == null || attributes == null) return null;
		return drawShape(command.realize(), attributes);
	}

	@Override
	public Rectangle2D drawImage(final BufferedImage img, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || img == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);
		if (attributes.getTextures() == null) {
			// Match LayerObject.addImage so DrawingAttributes.getColor() defaults to WHITE instead of CORE_COLOR.
			attributes.setTexture(img);
		}
		final boolean smooth = attributes.isSmoothTexture() || (data != null && data.isAntialias());
		final int texId = assetRegistry.registerBufferedImage(img, smooth);
		if (texId > 0) {
			emitImageQuad(builder, texId, img.getWidth(), img.getHeight(), attributes, smooth, pickId);
		}
		if (attributes.getBorder() != null) {
			emitGridLines(builder, img.getWidth(), img.getHeight(), attributes.getBorder());
		}
		return rect;
	}

	@Override
	public Rectangle2D drawPixels(final PixelDrawing command, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || command == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);
		if (attributes.getTextures() == null) {
			attributes.setTexture(command);
		}
		final boolean smooth = attributes.isSmoothTexture() || (data != null && data.isAntialias());
		final int texId = assetRegistry.registerImageProvider(getScope(), command, false, smooth, false);
		final int w = command.getCols(null);
		final int h = command.getRows(null);
		if (texId > 0) {
			emitImageQuad(builder, texId, w, h, attributes, smooth, pickId);
		}
		if (attributes.getBorder() != null) {
			emitGridLines(builder, w, h, attributes.getBorder());
		}
		return rect;
	}

	@Override
	public IChartPainter getChartPainter() { return chartPainter; }

	@Override
	public Rectangle2D drawChart(final BufferedImage chart) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || chart == null) return null;
		nativeChartLayerIds.remove(currentLayerId);
		final int texId = assetRegistry.registerBufferedImage(chart, true);
		if (texId <= 0) return null;
		emitChartQuad(builder, texId);
		return rect;
	}

	@Override
	public Rectangle2D drawChart(final IChart chart, final int rasterWidth, final int rasterHeight,
			final boolean antiAlias) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || chart == null) return null;
		final int width = Math.max(1, Math.abs(getLayerWidth()));
		final int height = Math.max(1, Math.abs(getLayerHeight()));
		if (chart.drawNative(getScope(), chartPainter, width, height, antiAlias)) {
			nativeChartLayerIds.add(currentLayerId);
			return rect;
		}
		activeChart3DRegions.remove(currentLayerId);
		nativeChartLayerIds.remove(currentLayerId);
		final boolean allowAsync = data != null && !data.isAutosave() && !GAMA.isInHeadLessMode() && !GAMA.isPaused()
				&& (surface == null || surface.getOutput() == null || !surface.getOutput().isPaused());
		final PixelDrawing pixels = chart.getPixelDrawing(width, height, rasterWidth, rasterHeight, antiAlias,
				allowAsync);
		if (pixels == null) return null;
		final int texId = assetRegistry.registerImageProvider(getScope(), pixels, false, true, false);
		if (texId <= 0) return null;
		emitChartQuad(builder, texId);
		return rect;
	}

	private void updateAnimationClock(final long nowNanos) {
		final boolean paused = GAMA.isPaused()
				|| (surface != null && surface.getOutput() != null && surface.getOutput().isPaused());
		final IScope scope = getScope();
		final int cycle = (scope != null && scope.getClock() != null) ? scope.getClock().getCycle() : -1;
		if (lastAnimTickNanos == 0L) {
			lastAnimTickNanos = nowNanos;
			lastAnimCycle = cycle;
			return;
		}
		if (!paused) {
			final double dt = (nowNanos - lastAnimTickNanos) * 1e-9d;
			if (dt > 0d && dt < 0.5d) {
				animTimeSeconds += dt;
			}
		} else if (cycle >= 0 && lastAnimCycle >= 0 && cycle != lastAnimCycle) {
			// Advance smoothly on manual single-step while keeping paused camera orbits frozen.
			animTimeSeconds += 1d / 24d;
		}
		lastAnimTickNanos = nowNanos;
		lastAnimCycle = cycle;
	}

	private static boolean isIdentityMat4(final float[] m) {
		return m[0] == 1f && m[5] == 1f && m[10] == 1f && m[15] == 1f && m[12] == 0f && m[13] == 0f && m[14] == 0f
				&& m[1] == 0f && m[2] == 0f && m[4] == 0f && m[6] == 0f && m[8] == 0f && m[9] == 0f;
	}

	@Override
	public Rectangle2D drawAsset(final IAsset file, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || file == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);
		final IScope scope = getScope();

		if (file instanceof GamaGeometryFile geomFile) {
			final String cacheKey = geomFile.getDrawingCacheKey(scope);
			final AssetRegistry.Resolved3DAsset resolved = assetRegistry.resolve3DAsset(scope, geomFile, cacheKey);
			if (resolved != null && resolved.partMeshAssetIds().length > 0) {
				final IEnvelope env = assetRegistry.getEnvelope(scope, geomFile, cacheKey);
				buildAssetModelMatrix(scratchModel, attributes, geomFile.getInitRotation(), env, geomFile.is2D());
				final int explicitTexId = resolveAttributeTexture(attributes, true);
				if (attributes.getTextures() == null && resolved.hasMaterials()) {
					// Preserve .mtl / glTF base colors & textures by preventing DrawingAttributes.getColor() from
					// falling back to CORE_COLOR when no explicit color: was given.
					attributes.setTexture(geomFile);
				}
				final IColor fill = attributes.getColor();
				final int baseFillRgba = fill != null ? packColor(fill, 1d) : WHITE_RGBA;
				final boolean baseTransparent = ((baseFillRgba >>> 24) & 0xFF) < 255;
				final int haloRgba = gama.ui.display.opengl4.producer.GeometryEncoder.packHaloRgba(attributes);
				final float haloWidthPx = haloRgba != 0
						? gama.ui.display.opengl4.producer.GeometryEncoder.resolveHaloWidth(attributes) : 0f;
				final float explicitGlow = gama.ui.display.opengl4.producer.GeometryEncoder.resolveGlow(attributes);

				final boolean animEnabled = attributes.isAnimationEnabled();
				final int[] meshIds = resolved.selectPartMeshIds(animEnabled, animTimeSeconds);
				final float[][] partTransforms = resolved.selectPartTransforms(animEnabled, animTimeSeconds);
				final int[] nodeMap = resolved.partLogicalNodeIndices();
				final boolean[] partTrans = resolved.partTranslucent();
				final float[] partGlow = resolved.partEmissiveGlow();

				for (int i = 0; i < meshIds.length; i++) {
					final int partMeshId = meshIds[i];
					if (partMeshId <= 0) continue;
					final int nodeIdx = (nodeMap != null && i < nodeMap.length) ? nodeMap[i] : 0;
					final float[] localMat =
							(partTransforms != null && nodeIdx < partTransforms.length) ? partTransforms[nodeIdx] : null;
					final Matrix4f instanceMat;
					if (localMat == null || isIdentityMat4(localMat)) {
						instanceMat = scratchModel;
					} else {
						scratchNodeMat.set(localMat);
						scratchModel.mul(scratchNodeMat, scratchPartModel);
						instanceMat = scratchPartModel;
					}
					final boolean isEmissive = partGlow != null && i < partGlow.length && partGlow[i] > 0f;
					// Self-illuminated sub-meshes (headlights, taillights) retain their authored emissive tint unless
					// highlighted as selected.
					final int slotFillRgba = (isEmissive && !attributes.isSelected())
							? ((baseFillRgba & 0xFF000000) | 0x00FFFFFF) : baseFillRgba;
					final boolean slotTransparent =
							baseTransparent || (partTrans != null && i < partTrans.length && partTrans[i]);
					final int flags = buildInstanceFlags(attributes, explicitTexId, slotTransparent);
					final float slotGlow = explicitGlow > 0f ? explicitGlow : (isEmissive ? partGlow[i] : 0f);
					builder.addInstance(partMeshId, MeshLibrary.MESH_NONE, explicitTexId, slotTransparent, false,
							instanceMat, slotFillRgba, haloRgba, haloWidthPx, slotGlow, flags, pickId, 0f, 0f, 1f, 1f);
				}
				return rect;
			}
			final IShape geom = geomFile.getGeometry(scope);
			return geom == null ? null : drawShape(geom.getInnerGeometry(), attributes);
		}

		if (file instanceof IImageProvider iip) {
			if (attributes.getTextures() == null) {
				// Match LayerObject.addImage so DrawingAttributes.getColor() defaults to WHITE instead of CORE_COLOR.
				attributes.setTexture(iip);
			}
			final boolean smooth = attributes.isSmoothTexture() || (data != null && data.isAntialias());
			final int texId = assetRegistry.registerImageProvider(scope, iip, attributes.useCache(), smooth, false,
					attributes.isAnimationEnabled());
			if (texId > 0) {
				emitImageQuad(builder, texId, iip.getCols(scope), iip.getRows(scope), attributes, smooth, pickId);
			}
			return rect;
		}
		return null;
	}

	@Override
	public Rectangle2D drawField(final IField values, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || values == null || attributes == null) return null;
		applyHighlight(attributes);
		final int pickId = builder.registerPick(attributes);
		final FieldEncoder encoder = fieldEncoder;
		if (encoder != null) {
			encoder.encode(this, builder, values, attributes, pickId);
			return rect;
		}
		return null;
	}

	@Override
	public Rectangle2D drawString(final String string, final IDrawingAttributes attributes) {
		final LayerBuilder builder = currentBuilder;
		if (builder == null || string == null || string.isEmpty() || attributes == null) return null;
		final int pickId = builder.registerPick(attributes);
		final TextEncoder encoder = textEncoder;
		if (encoder != null) {
			encoder.encode(this, builder, string, attributes, pickId);
			return null;
		}

		final IPoint loc = attributes.getLocation();
		final IPoint anchor = attributes.getAnchor();
		final AxisAngle rot = attributes.getRotation();
		final float rx = rot != null ? (float) rot.getX() : 0f;
		final float ry = rot != null ? (float) -rot.getY() : 0f;
		final float rz = rot != null ? (float) rot.getZ() : 1f;
		final float angleDeg = rot != null ? (float) -rot.getAngle() : 0f;

		final IFont font = attributes.getFont();
		final String family = font != null && font.getName() != null ? font.getName() : Font.SANS_SERIF;
		final int awtStyle = font != null ? font.getStyle() : Font.PLAIN;
		final int styleFlags = ((awtStyle & Font.BOLD) != 0 ? LayerPacket.FontSpec.STYLE_BOLD : 0)
				| ((awtStyle & Font.ITALIC) != 0 ? LayerPacket.FontSpec.STYLE_ITALIC : 0);
		final float sizePt = font != null ? Math.max(1f, font.getSize()) : 12f;

		final int rgba = packColor(attributes.getColor(), 1d);
		final int haloRgba = gama.ui.display.opengl4.producer.GeometryEncoder.packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0
				? gama.ui.display.opengl4.producer.GeometryEncoder.resolveHaloWidth(attributes) : 0f;
		final int borderRgba = packColor(attributes.getBorder(), 1d);
		final float depth = attributes.getDepth() != null ? attributes.getDepth().floatValue() : 0f;
		final boolean adaptive = attributes instanceof TextDrawingAttributes tda && tda.isAdaptiveDraw();

		builder.addText(new LayerPacket.TextCommand(string,
				loc != null ? (float) loc.getX() : 0f,
				loc != null ? (float) -loc.getY() : 0f,
				loc != null ? (float) loc.getZ() : 0f,
				anchor != null ? (float) anchor.getX() : 0f,
				anchor != null ? (float) anchor.getY() : 0f,
				angleDeg, rx, ry, rz,
				new LayerPacket.FontSpec(family, styleFlags, sizePt),
				rgba, haloRgba, haloWidthPx, depth, attributes.isPerspective(), adaptive, attributes.isEmpty(), borderRgba,
				pickId));
		return null;
	}

	// -------------------------------------------------------------------------
	// Camera and dimension queries (lock-free via volatile CameraSnapshot)
	// -------------------------------------------------------------------------

	// Return raw renderer (Y-negated) coordinates matching JOGLRenderer: GamlExpressionFactory unconditionally calls
	// .yNegated() when evaluating #camera_location, #camera_target, #camera_orientation, #camera_up, and #camera_right.
	@Override
	public IPoint getCameraPos() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) return GamaPointFactory.create(snap.eyeX(), snap.eyeY(), snap.eyeZ());
		return data != null ? data.getCameraPos() : GamaPointFactory.getNullPoint();
	}

	@Override
	public IPoint getCameraTarget() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) return GamaPointFactory.create(snap.targetX(), snap.targetY(), snap.targetZ());
		return data != null ? data.getCameraTarget() : GamaPointFactory.getNullPoint();
	}

	@Override
	public IPoint getCameraOrientation() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) return GamaPointFactory.create(snap.orientX(), snap.orientY(), snap.orientZ());
		return data != null ? data.getCameraOrientation() : GamaPointFactory.getNullPoint();
	}

	@Override
	public IPoint getCameraUp() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) return GamaPointFactory.create(snap.upX(), snap.upY(), snap.upZ());
		return GamaPointFactory.create(0d, 0d, 1d);
	}

	@Override
	public IPoint getCameraRight() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) return GamaPointFactory.create(snap.rightX(), snap.rightY(), snap.rightZ());
		return GamaPointFactory.create(1d, 0d, 0d);
	}

	@Override
	public int getViewWidth() {
		final CameraSnapshot snap = cameraSnapshot;
		return snap != null && snap.logicalWidth() > 0 ? snap.logicalWidth() : super.getViewWidth();
	}

	@Override
	public int getViewHeight() {
		final CameraSnapshot snap = cameraSnapshot;
		return snap != null && snap.logicalHeight() > 0 ? snap.logicalHeight() : super.getViewHeight();
	}

	@Override
	public int getDisplayWidth() {
		final double scale = worldLayoutScale();
		if (scale > 0d && data != null) return (int) Math.round(data.getEnvWidth() * scale);
		// Avoid super.getDisplayWidth() -> surface.getDisplayWidth() -> graphics.getDisplayWidth() recursion when
		// dimensions are temporarily 0 (e.g. during reload before the first CameraSnapshot).
		return getViewWidth();
	}

	@Override
	public int getDisplayHeight() {
		final double scale = worldLayoutScale();
		if (scale > 0d && data != null) return (int) Math.round(data.getEnvHeight() * scale);
		return getViewHeight();
	}

	@Override
	public double getDevicePixelRatio() {
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null && snap.logicalWidth() > 0 && snap.physicalWidth() > 0) {
			return (double) snap.physicalWidth() / snap.logicalWidth();
		}
		return 1d;
	}

	@Override
	public double getxRatioBetweenPixelsAndModelUnits() {
		if (getCoordinateSystem() == LayerCoordinates.SCREEN) return 1d;
		if (currentLayer != null && currentLayer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
			if (currentLayer instanceof OverlayLayer overlay) return overlay.getData().getContentRatio();
			final double envW = getEnvWidth();
			return envW > 0d ? currentLayer.getData().getSizeInPixels().getX() / envW : 1d;
		}
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null && snap.xRatio() > 0f) return snap.xRatio();
		return super.getxRatioBetweenPixelsAndModelUnits();
	}

	@Override
	public double getyRatioBetweenPixelsAndModelUnits() {
		if (getCoordinateSystem() == LayerCoordinates.SCREEN) return 1d;
		if (currentLayer != null && currentLayer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
			if (currentLayer instanceof OverlayLayer overlay) return overlay.getData().getContentRatio();
			final double envH = getEnvHeight();
			return envH > 0d ? currentLayer.getData().getSizeInPixels().getY() / envH : 1d;
		}
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null && snap.yRatio() > 0f) return snap.yRatio();
		return super.getyRatioBetweenPixelsAndModelUnits();
	}

	@Override
	public double getAbsoluteRatioBetweenPixelsAndModelsUnits() {
		if (getCoordinateSystem() == LayerCoordinates.SCREEN) return 1d;
		if (currentLayer != null && currentLayer.getData().getCoordinates() == LayerCoordinates.SCREEN) {
			return Math.min(getxRatioBetweenPixelsAndModelUnits(), getyRatioBetweenPixelsAndModelUnits());
		}
		final double envW = getEnvWidth();
		final double envH = getEnvHeight();
		if (envW > 0d && envH > 0d) {
			return Math.min(getViewHeight() / envH, getViewWidth() / envW);
		}
		return 1d;
	}

	@Override
	public IEnvelope getVisibleRegion() {
		if (currentLayer != null && currentLayer.getData().getCoordinates() == LayerCoordinates.SCREEN) return null;
		final CameraSnapshot snap = cameraSnapshot;
		if (snap != null) {
			return GamaEnvelopeFactory.of(snap.visMinX(), snap.visMaxX(), -snap.visMaxY(), -snap.visMinY(), 0d, 0d);
		}
		return surface != null ? surface.getVisibleRegionForLayer(currentLayer) : null;
	}

	// -------------------------------------------------------------------------
	// Shared helpers for encoders
	// -------------------------------------------------------------------------

	/** Applies display highlight color when highlight mode is active. */
	public void applyHighlight(final IDrawingAttributes attributes) {
		if (highlight && data != null && attributes != null) {
			attributes.setHighlighted(data.getHighlightColor());
		}
	}

	/** Packs an {@link IColor} multiplied by {@code layerAlpha} into little-endian RGBA8 ({@code 0} if null). */
	public static int packColor(final IColor color, final double layerAlpha) {
		if (color == null) return 0;
		final int a = Math.clamp((int) Math.round(color.alpha() * Math.clamp(layerAlpha, 0d, 1d)), 0, 255);
		return VertexLayouts.packRgba8(color.red(), color.green(), color.blue(), a);
	}

	/** Returns the maximum environment dimension, or {@code 0} before display data is attached. */
	public double getMaxEnvDim() { return data != null ? data.getMaxEnvDim() : 0d; }

	/** Resolves the first texture stored on {@code attributes}, returning {@code 0} when untextured. */
	public int resolveAttributeTexture(final IDrawingAttributes attributes, final boolean repeating) {
		return resolveAttributeTexture(attributes, 0, repeating);
	}

	/**
	 * Resolves the texture stored at {@code index} on {@code attributes} (e.g., {@code 0} for primary, {@code 1} for
	 * alternate lateral faces), returning {@code 0} when absent.
	 */
	public int resolveAttributeTexture(final IDrawingAttributes attributes, final int index, final boolean repeating) {
		if (attributes == null || index < 0) return 0;
		final List<?> textures = attributes.getTextures();
		if (textures == null || index >= textures.size()) return 0;
		final Object source = textures.get(index);
		// Match legacy OpenGL texture filtering: use smooth/mipmapped sampling when antialiasing or smooth is active.
		final boolean smooth = attributes.isSmoothTexture() || (data != null && data.isAntialias());
		if (source instanceof IImageProvider provider) {
			return assetRegistry.registerImageProvider(getScope(), provider, attributes.useCache(), smooth, repeating,
					attributes.isAnimationEnabled());
		}
		if (source instanceof BufferedImage image) {
			return assetRegistry.registerBufferedImage(image, smooth, repeating);
		}
		return 0;
	}

	// -------------------------------------------------------------------------
	// Internal frame / descriptor / encoding helpers
	// -------------------------------------------------------------------------

	private IScope getScope() { return surface == null ? null : surface.getScope(); }

	private GeneralSynchronizer consumeCurrentSynchronizer() {
		return pendingSynchronizer.getAndSet(null);
	}

	private double worldLayoutScale() {
		final double snap = frameWorldLayoutScale;
		if (Double.isFinite(snap)) return snap;
		return computeWorldLayoutScale();
	}

	private double computeWorldLayoutScale() {
		if (data == null || surface == null) return 0d;
		final double envW = data.getEnvWidth();
		final double envH = data.getEnvHeight();
		final int viewW = getViewWidth();
		final int viewH = getViewHeight();
		if (envW <= 0d || envH <= 0d || viewW <= 0 || viewH <= 0) return 0d;
		return Math.min(viewW / envW, viewH / envH) * surface.getZoomLevel();
	}

	private LayerDescriptor[] buildLayerDescriptors(final Set<Integer> currLayerIds) {
		if (surface == null) return new LayerDescriptor[0];
		final List<ILayer> items = surface.getManager().getItems();
		if (items == null || items.isEmpty()) return new LayerDescriptor[0];

		final LayerDescriptor[] descriptors = new LayerDescriptor[items.size()];
		final IScope scope = getScope();
		final double displayW = getDisplayWidth();
		final double displayH = getDisplayHeight();
		final double envW = data != null ? data.getEnvWidth() : 0d;
		final double envH = data != null ? data.getEnvHeight() : 0d;
		final double maxEnvDim = data != null ? data.getMaxEnvDim() : 0d;

		for (int order = 0; order < items.size(); order++) {
			final ILayer layer = items.get(order);
			final int id = layerIdOf(layer);
			currLayerIds.add(id);

			final ILayerData ld = layer.getData();
			final boolean isScreen = ld.getCoordinates() == LayerCoordinates.SCREEN;
			// Native vector charts emit coordinates in 1:1 logical layer pixels, matching TextPass.renderScreenTexts.
			final boolean contentIsScreen = ld.getContentCoordinates() == LayerCoordinates.SCREEN
					|| (isScreen && nativeChartLayerIds.contains(id));
			final boolean isStatic = !ld.isDynamic();
			final boolean visible = Boolean.TRUE.equals(ld.isVisible());
			final boolean selectable = Boolean.TRUE.equals(ld.isSelectable());
			final boolean fading = Boolean.TRUE.equals(ld.getFading());
			final int traceCap = ld.getTrace() == null ? 0 : Math.max(0, ld.getTrace());
			final Double transp = ld.getTransparency(scope);
			final float alpha = (float) Math.clamp(1d - (transp == null ? 0d : transp), 0d, 1d);

			final Point posPx = ld.getPositionInPixels();
			final Point sizePx = ld.getSizeInPixels();
			final int screenX = posPx != null ? posPx.x : 0;
			final int screenY = posPx != null ? posPx.y : 0;
			final int screenW = sizePx != null ? sizePx.x : 0;
			final int screenH = sizePx != null ? sizePx.y : 0;

			float offX = 0f, offY = 0f, offZ = 0f;
			float scaleX = 1f, scaleY = 1f, scaleZ = 1f;
			float rotAngleDeg = 0f;
			if (!isScreen) {
				final IPoint pos = ld.getPosition();
				if (pos != null) {
					offX = (float) pos.getX();
					offY = (float) -pos.getY();
					offZ = (float) (maxEnvDim * pos.getZ());
				}
				final IPoint sz = ld.getSize();
				final double zScale = sz != null && sz.getZ() > 0d ? sz.getZ() : 1d;
				// Compute world-layer XY scale directly in model units instead of screenW/displayW: smooth zoom
				// updates zoomLevel on the animator thread while layers encode on the simulation thread, so dividing
				// integer pixel sizes by a changing display width caused world layers to jitter and shift diagonally.
				if (ld instanceof LayerData layerData) {
					if (layerData.isDefaultSize() || sz == null) {
						scaleX = 1f;
						scaleY = 1f;
					} else {
						scaleX = envW > 0d ? (float) (sz.getX() / envW) : 1f;
						scaleY = envH > 0d ? (float) (sz.getY() / envH) : 1f;
					}
				} else {
					scaleX = displayW > 0d && screenW > 0 ? (float) (screenW / displayW) : 1f;
					scaleY = displayH > 0d && screenH > 0 ? (float) (screenH / displayH) : 1f;
				}
				scaleZ = (float) zScale;
				final Double rot = ld.getRotation();
				rotAngleDeg = rot == null ? 0f : -(float) rot.doubleValue();
			}

			int bgRgba = 0;
			int borderRgba = 0;
			boolean rounded = false;
			CameraState pipCamera = null;
			float pipExposure = 1f;
			float pipDof = 0f;
			if (ld instanceof FramedLayerData fld) {
				bgRgba = packColor(fld.getBackgroundColor(), 1d);
				borderRgba = packColor(fld.getBorderColor(), 1d);
			}
			if (ld instanceof OverlayLayerData old) {
				rounded = old.isRounded();
				if (isScreen) {
					final String camName = old.getCamera();
					if (camName != null && !camName.isBlank()) {
						final IDisplayData dd = surface.getData();
						final ICameraDefinition camDef = dd != null ? dd.getCameraDefinition(camName) : null;
						if (camDef != null && dd != null) {
							pipCamera = buildPipCameraState(camDef, dd, envW, envH);
							pipExposure = (float) Math.clamp(camDef.getExposure(), 0.1d, 8d);
							pipDof = (float) Math.clamp(camDef.getDof(), 0d, 4d);
						}
					}
				}
			}

			final boolean showCornerAnchors = isScreen && layer instanceof AbstractLayer al
					&& al.shouldDrawCornerAnchors();
			final int activeCorner = showCornerAnchors && layer instanceof AbstractLayer al
					? al.getHighlightedCorner() : -1;
			final long revision = pendingLayerRevisions.getOrDefault(id, layerRevisions.getOrDefault(id, 0L));
			descriptors[order] = new LayerDescriptor(id, order, visible, isStatic, isScreen, contentIsScreen,
					selectable, fading, traceCap, alpha, offX, offY, offZ, scaleX, scaleY, scaleZ, rotAngleDeg, 0f, 0f,
					1f, screenX, screenY, screenW, screenH, bgRgba, borderRgba, rounded, revision, pipCamera,
					pipExposure, pipDof, showCornerAnchors, activeCorner);
		}
		return descriptors;
	}

	private static CameraState buildPipCameraState(final ICameraDefinition camDef, final IDisplayData dd,
			final double envW, final double envH) {
		final IPoint pos = camDef.getLocation();
		final IPoint target = camDef.getTarget();
		final double maxEnvDim = Math.max(1e-6d, Math.max(envW, envH));
		final float px = pos != null ? (float) pos.getX() : (float) (envW * 0.5d);
		final float py = pos != null ? (float) pos.getY() : (float) (-envH * 0.5d);
		final float pz = pos != null ? (float) pos.getZ() : (float) (maxEnvDim * 1.5d);
		final float tx = target != null ? (float) target.getX() : (float) (envW * 0.5d);
		final float ty = target != null ? (float) target.getY() : (float) (-envH * 0.5d);
		final float tz = target != null ? (float) target.getZ() : 0f;

		final double dx = px - tx;
		final double dy = py - ty;
		final double dz = pz - tz;
		final double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		float ux = 0f;
		float uy = 1f;
		float uz = 0f;
		if (dist > 1e-6d) {
			double thetaRad = Math.atan2(dy, dx);
			if (thetaRad == 0d && Math.abs(dy) < 1e-9d && Math.abs(dx) < 1e-9d) {
				thetaRad = -Math.PI * 0.5d;
			}
			final double cosPhi = Math.clamp(dz / dist, -1d, 1d);
			final double phiRad = Math.acos(cosPhi);
			final double cp = Math.cos(phiRad);
			ux = (float) (-Math.cos(thetaRad) * cp);
			uy = (float) (-Math.sin(thetaRad) * cp);
			uz = (float) Math.sin(phiRad);
		}

		final boolean ortho = dd.isOrtho();
		final double baseDist = Math.max(1e-6d, maxEnvDim * dd.getCameraDistanceCoefficient());
		final float orthoZoom = ortho && dist > 0d ? (float) Math.max(1e-4d, dist / baseDist) : 1f;
		final Double lensVal = camDef.getLens();
		final float fov = lensVal != null && lensVal.doubleValue() > 0d ? lensVal.floatValue() : 45f;

		final boolean hasRot = dd.hasRotation();
		final IPoint rotAxis = hasRot ? dd.getRotationAxis() : null;
		final IPoint rotCenter = hasRot ? dd.getRotationCenter() : null;
		final float rotAngle = hasRot ? (float) dd.getRotationAngle() : 0f;

		return new CameraState(px, py, pz, tx, ty, tz, ux, uy, uz, fov, (float) dd.getzNear(), (float) dd.getzFar(),
				ortho, orthoZoom, 1f, hasRot, rotAngle, rotAxis != null ? (float) rotAxis.getX() : 0f,
				rotAxis != null ? (float) rotAxis.getY() : 0f, rotAxis != null ? (float) rotAxis.getZ() : 1f,
				rotCenter != null ? (float) rotCenter.getX() : 0f, rotCenter != null ? (float) rotCenter.getY() : 0f,
				rotCenter != null ? (float) rotCenter.getZ() : 0f);
	}

	private int[] computeDeletedLayerIdsLocked(final Set<Integer> currLayerIds) {
		if (prevLayerIds.isEmpty()) return EMPTY_DELETED;
		List<Integer> removed = null;
		for (final int oldId : prevLayerIds) {
			if (!currLayerIds.contains(oldId)) {
				if (removed == null) {
					removed = new ArrayList<>();
				}
				removed.add(oldId);
			}
		}
		if (removed == null) return EMPTY_DELETED;
		final int[] result = new int[removed.size()];
		for (int i = 0; i < removed.size(); i++) {
			final int id = removed.get(i);
			result[i] = id;
			pickTables.remove(id);
			layerRevisions.remove(id);
			invalidatedLayerIds.remove(id);
			nativeChartLayerIds.remove(id);
			builderPool.removeLayer(id);
			assetRegistry.removeLayer(id);
		}
		return result;
	}

	private FrameDescriptor buildFrameDescriptor() {
		final IColor bg = frameBackgroundOverride != null ? frameBackgroundOverride
				: data != null ? data.getBackgroundColor() : null;
		final int bgRgba = bg != null ? packColor(bg, 1d) : WHITE_RGBA;

		final EffectSettings effects = resolveEffectSettings(data);
		final boolean lightingEnabled = data != null && data.isLightOn();
		float ambientR = 1f, ambientG = 1f, ambientB = 1f;
		LightState[] lights = EMPTY_LIGHTS;
		if (data != null && data.getLights() != null && !data.getLights().isEmpty()) {
			final ILightDefinition ambientDef = data.getLights().get(ILightDefinition.ambient);
			if (ambientDef != null) {
				if (ambientDef.isActive() && ambientDef.getIntensity() != null) {
					final IColor c = ambientDef.getIntensity();
					ambientR = c.red() / 255f;
					ambientG = c.green() / 255f;
					ambientB = c.blue() / 255f;
				} else if (lightingEnabled) {
					ambientR = 0f;
					ambientG = 0f;
					ambientB = 0f;
				}
			}
			if (lightingEnabled) {
				final List<LightState> activeLights = new ArrayList<>(Math.min(MAX_LIGHTS, data.getLights().size()));
				for (final ILightDefinition def : data.getLights().values()) {
					if (activeLights.size() >= MAX_LIGHTS) break;
					if (def == null || ILightDefinition.ambient.equals(def.getName()) || !def.isActive()) continue;
					activeLights.add(toLightState(def, effects.shadows()));
				}
				if (!activeLights.isEmpty()) {
					lights = activeLights.toArray(LightState[]::new);
				}
			}
		}

		final Supplier<SurfaceOverlayState> stateProvider = surfaceStateProvider;
		final SurfaceOverlayState overlayState = stateProvider != null ? stateProvider.get() : null;
		final SurfaceOverlayState effOverlay = overlayState != null ? overlayState : SurfaceOverlayState.NONE;

		final boolean keystoneActive = (data != null && data.isKeystoneDefined()) || effOverlay.keystoneHelperActive();
		final float[] keystoneCorners = extractKeystoneCorners(data == null ? null : data.getKeystone());

		final boolean drawRoi;
		float roiMinX = 0f, roiMinY = 0f, roiMaxX = 0f, roiMaxY = 0f, roiMaxZ = 0f;
		final IEnvelope roi = surface instanceof IDisplaySurface.OpenGL glSurface ? glSurface.getROIDimensions() : null;
		if (roi != null) {
			// GL4CameraController already stores the ROI envelope in Y-negated renderer coordinates.
			drawRoi = true;
			roiMinX = (float) roi.getMinX();
			roiMinY = (float) roi.getMinY();
			roiMaxX = (float) roi.getMaxX();
			roiMaxY = (float) roi.getMaxY();
			roiMaxZ = (float) roi.getMaxZ();
		} else {
			drawRoi = false;
		}

		final boolean zFighting = GamaPreferences.Displays.OPENGL_Z_FIGHTING.getValue();
		final float zFactor = GamaPreferences.Displays.OPENGL_Z_FACTOR.getValue().floatValue();

		return new FrameDescriptor(bgRgba, ambientR, ambientG, ambientB,
				data != null ? (float) data.getEnvWidth() : 0f,
				data != null ? (float) data.getEnvHeight() : 0f,
				data != null ? (float) data.getMaxEnvDim() : 0f,
				lightingEnabled,
				data != null && data.isWireframe(),
				data != null && data.isMapOrder(),
				data != null && data.isOrtho(),
				data != null && data.isAntialias(),
				data != null && data.isShowfps(),
				data != null && data.isDrawEnv(),
				zFactor, zFighting, lights, effects, keystoneActive, keystoneCorners,
				drawRoi, roiMinX, roiMinY, roiMaxX, roiMaxY, roiMaxZ,
				effOverlay.drawRotationHelper(), effOverlay.rotHelperX(), effOverlay.rotHelperY(),
				effOverlay.rotHelperZ(), effOverlay.rotHelperRadius());
	}

	private static LightState toLightState(final ILightDefinition def, final boolean displayShadowsEnabled) {
		final IColor c = def.getIntensity();
		final float r = c != null ? c.red() / 255f : 1f;
		final float g = c != null ? c.green() / 255f : 1f;
		final float b = c != null ? c.blue() / 255f : 1f;
		final float ac = (float) def.getConstantAttenuation();
		final float al = (float) def.getLinearAttenuation();
		final float aq = (float) def.getQuadraticAttenuation();
		final String type = def.getType();
		final IPoint loc = def.getLocation();
		final IPoint dir = def.getDirection();
		final double rawBias = def.getShadowBias();
		final float shadowBias = Double.isFinite(rawBias) ? (float) Math.max(0d, rawBias) : 0.001f;
		final Boolean shadowOverride = def.getShadowCastingOverride();
		// When shadow: is omitted, only #default inherits display shadows: true so extra lights stay opt-in.
		final boolean defaultAutoShadow = displayShadowsEnabled && IKeyword.DEFAULT.equals(def.getName());
		final boolean directionalOrSpotShadow = shadowOverride != null ? shadowOverride.booleanValue()
				: defaultAutoShadow;

		if (ILightDefinition.direction.equals(type)) {
			// Match LightHelper: directional light vector points toward the light source in Y-negated GL space.
			final float dx = dir != null ? (float) -dir.getX() : 0f;
			final float dy = dir != null ? (float) dir.getY() : 0f;
			final float dz = dir != null ? (float) -dir.getZ() : 1f;
			return new LightState(LightState.KIND_DIRECTIONAL, 0f, 0f, 0f, dx, dy, dz, r, g, b, ac, al, aq, -1f,
					directionalOrSpotShadow, shadowBias, Boolean.TRUE.equals(def.isDrawing()));
		}

		final float px = loc != null ? (float) loc.getX() : 0f;
		final float py = loc != null ? (float) -loc.getY() : 0f;
		final float pz = loc != null ? (float) loc.getZ() : 1f;
		final float dx = dir != null ? (float) dir.getX() : 0f;
		final float dy = dir != null ? (float) -dir.getY() : 0f;
		final float dz = dir != null ? (float) dir.getZ() : -1f;

		if (ILightDefinition.spot.equals(type)) {
			final float cutoff = def.getAngle() != 180d ? (float) Math.cos(Math.toRadians(def.getAngle())) : -1f;
			return new LightState(LightState.KIND_SPOT, px, py, pz, dx, dy, dz, r, g, b, ac, al, aq, cutoff,
					directionalOrSpotShadow, shadowBias, Boolean.TRUE.equals(def.isDrawing()));
		}

		return new LightState(LightState.KIND_POINT, px, py, pz, dx, dy, dz, r, g, b, ac, al, aq, -1f, false,
				shadowBias, Boolean.TRUE.equals(def.isDrawing()));
	}

	private static float[] extractKeystoneCorners(final ICoordinates coords) {
		if (coords == null || coords.size() < 4) return IDENTITY_KEYSTONE;
		final IPoint[] pts = coords.toPointsArray();
		if (pts == null || pts.length < 4) return IDENTITY_KEYSTONE;
		final float[] out = new float[8];
		for (int i = 0; i < 4; i++) {
			final IPoint p = pts[i];
			out[i * 2] = p != null ? (float) p.getX() : IDENTITY_KEYSTONE[i * 2];
			out[i * 2 + 1] = p != null ? (float) p.getY() : IDENTITY_KEYSTONE[i * 2 + 1];
		}
		return out;
	}

	private void emitSdf2D(final LayerBuilder builder, final boolean circle, final double cx, final double cy,
			final double cz, final double halfW, final double halfH, final double cornerRadius,
			final IDrawingAttributes attributes, final int pickId) {
		final boolean filled = !attributes.isEmpty();
		final int fillRgba = filled ? packColor(attributes.getColor(), 1d) : 0;
		// Match GAMA wireframe/empty semantics: fall back to fill color when border is omitted on empty shapes.
		final IColor effectiveBorder = !filled && attributes.getBorder() == null ? attributes.getColor()
				: attributes.getBorder();
		final int borderRgba = packColor(effectiveBorder, 1d);
		final boolean hasFill = filled && fillRgba != 0;
		final boolean hasBorder = borderRgba != 0;
		if (!hasFill && !hasBorder) return;

		final int haloRgba = gama.ui.display.opengl4.producer.GeometryEncoder.packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0
				? gama.ui.display.opengl4.producer.GeometryEncoder.resolveHaloWidth(attributes) : 0f;
		final boolean hasHalo = haloRgba != 0 && haloWidthPx > 0f;

		int flags = 0;
		if (circle) flags |= VertexLayouts.SDF_FLAG_CIRCLE;
		if (hasFill) flags |= VertexLayouts.SDF_FLAG_FILLED;
		if (hasBorder) flags |= VertexLayouts.SDF_FLAG_BORDER;
		if (hasHalo) flags |= VertexLayouts.SDF_FLAG_HALO;
		if (attributes.isSelected()) flags |= VertexLayouts.SDF_FLAG_SELECTED;
		if (attributes.isLighting()) flags |= VertexLayouts.SDF_FLAG_LIT;

		final boolean transparent = (hasFill && ((fillRgba >>> 24) & 0xFF) < 255)
				|| (hasBorder && ((borderRgba >>> 24) & 0xFF) < 255);
		final float borderWidthPx = hasBorder
				? (attributes.getLineWidth() != null ? attributes.getLineWidth().floatValue() : 1f) : 0f;

		builder.addSdf2D(transparent, (float) cx, (float) -cy, (float) cz, (float) halfW, (float) halfH,
				(float) cornerRadius, borderWidthPx, haloWidthPx, fillRgba, borderRgba, haloRgba, flags, pickId);
	}

	private void emitBuiltInInstance(final LayerBuilder builder, final int builtInMeshId, final int texId,
			final int altTexId, final double cx, final double cy, final double cz, final double sx, final double sy,
			final double sz, final IDrawingAttributes attributes, final int pickId) {
		if (attributes.isEmpty()) return;
		scratchModel.identity().translate((float) cx, (float) -cy, (float) cz);
		applyRotation(scratchModel, attributes.getRotation());
		scratchModel.scale((float) sx, (float) sy, (float) sz);

		final int fillRgba = packColor(attributes.getColor(), 1d);
		if (fillRgba == 0 && texId <= 0 && altTexId <= 0) return;
		final int effectiveRgba = fillRgba != 0 ? fillRgba : WHITE_RGBA;
		final boolean transparent = ((effectiveRgba >>> 24) & 0xFF) < 255;
		final int flags = buildInstanceFlags(attributes, Math.max(texId, altTexId), transparent);
		final int haloRgba = gama.ui.display.opengl4.producer.GeometryEncoder.packHaloRgba(attributes);
		final float haloWidthPx = haloRgba != 0
				? gama.ui.display.opengl4.producer.GeometryEncoder.resolveHaloWidth(attributes) : 0f;
		final float glow = gama.ui.display.opengl4.producer.GeometryEncoder.resolveGlow(attributes);
		builder.addInstance(MeshLibrary.MESH_NONE, builtInMeshId, texId, altTexId, transparent, false, scratchModel,
				effectiveRgba, haloRgba, haloWidthPx, glow, flags, pickId, 0f, 0f, 1f, 1f);
	}

	/**
	 * Emits crisp polyline wireframe/border edges matching {@link MeshLibrary#MESH_CUBE} ({@code [-0.5, 0.5]^2 x [0, 1]})
	 * or {@link MeshLibrary#MESH_SQUARE} ({@code [-0.5, 0.5]^2} at {@code z = 0}) so {@code wireframe: true} and
	 * {@code border:} work on parametric primitives without producing a solid filled cube.
	 */
	private void emitBoxWireframe(final LayerBuilder builder, final double cx, final double cy, final double cz,
			final double width, final double height, final double depth, final IDrawingAttributes attributes,
			final IColor borderColor, final int pickId) {
		final int rgba = packColor(borderColor, 1d);
		if (rgba == 0) return;
		final float widthRaw = gama.ui.display.opengl4.producer.PolylineEncoder.resolveLineWidth(attributes);
		if (widthRaw == 0f) return;

		scratchModel.identity().translate((float) cx, (float) -cy, (float) cz);
		applyRotation(scratchModel, attributes.getRotation());
		scratchModel.scale((float) width, (float) height, depth > 0d ? (float) depth : 1f);

		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final boolean worldWidth = widthRaw < 0f;
		final int cap = gama.ui.display.opengl4.producer.PolylineEncoder.resolveCap(attributes);
		final int join = gama.ui.display.opengl4.producer.PolylineEncoder.resolveJoin(attributes);
		final int style = gama.ui.display.opengl4.producer.PolylineEncoder.resolveStyle(attributes);

		emitUnitSquareRing(builder, 0f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
		if (depth > 0d) {
			emitUnitSquareRing(builder, 1f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
			emitTransformedEdge(builder, -0.5f, -0.5f, 0f, -0.5f, -0.5f, 1f, rgba, transparent, worldWidth, widthRaw,
					cap, join, style, pickId);
			emitTransformedEdge(builder, 0.5f, -0.5f, 0f, 0.5f, -0.5f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
					join, style, pickId);
			emitTransformedEdge(builder, 0.5f, 0.5f, 0f, 0.5f, 0.5f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
					join, style, pickId);
			emitTransformedEdge(builder, -0.5f, 0.5f, 0f, -0.5f, 0.5f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
					join, style, pickId);
		}
	}

	/**
	 * Emits wireframe/border edges for built-in primitive types when {@code wireframe: true} or {@code border:} is set.
	 */
	private void emitBuiltInWireframe(final LayerBuilder builder, final IShape.Type type, final double cx,
			final double cy, final double cz, final double sx, final double sy, final double sz,
			final IDrawingAttributes attributes, final IColor borderColor, final int pickId) {
		if (type == IShape.Type.CUBE || type == IShape.Type.BOX || type == IShape.Type.SQUARE
				|| type == IShape.Type.ROUNDED) {
			emitBoxWireframe(builder, cx, cy, cz, sx, sy,
					type == IShape.Type.SQUARE || type == IShape.Type.ROUNDED ? 0d : sz, attributes, borderColor,
					pickId);
			return;
		}
		final int rgba = packColor(borderColor, 1d);
		if (rgba == 0) return;
		final float widthRaw = gama.ui.display.opengl4.producer.PolylineEncoder.resolveLineWidth(attributes);
		if (widthRaw == 0f) return;

		scratchModel.identity().translate((float) cx, (float) -cy, (float) cz);
		applyRotation(scratchModel, attributes.getRotation());
		scratchModel.scale((float) sx, (float) sy, (float) sz);

		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final boolean worldWidth = widthRaw < 0f;
		final int cap = gama.ui.display.opengl4.producer.PolylineEncoder.resolveCap(attributes);
		final int join = gama.ui.display.opengl4.producer.PolylineEncoder.resolveJoin(attributes);
		final int style = gama.ui.display.opengl4.producer.PolylineEncoder.resolveStyle(attributes);

		switch (type) {
			case PYRAMID -> {
				emitUnitSquareRing(builder, 0f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
				emitTransformedEdge(builder, -0.5f, -0.5f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
						join, style, pickId);
				emitTransformedEdge(builder, 0.5f, -0.5f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
						join, style, pickId);
				emitTransformedEdge(builder, 0.5f, 0.5f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
						join, style, pickId);
				emitTransformedEdge(builder, -0.5f, 0.5f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
						join, style, pickId);
			}
			case CIRCLE -> emitUnitCircleRing(builder, 0, 0f, rgba, transparent, worldWidth, widthRaw, cap, join, style,
					pickId);
			case CYLINDER, LINECYLINDER -> {
				emitUnitCircleRing(builder, 0, 0f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
				emitUnitCircleRing(builder, 0, 1f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
				if (attributes.isEmpty()) {
					emitTransformedEdge(builder, 1f, 0f, 0f, 1f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, -1f, 0f, 0f, -1f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, 0f, 1f, 0f, 0f, 1f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, 0f, -1f, 0f, 0f, -1f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
				}
			}
			case CONE -> {
				emitUnitCircleRing(builder, 0, 0f, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
				if (attributes.isEmpty()) {
					emitTransformedEdge(builder, 1f, 0f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, -1f, 0f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, 0f, 1f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
					emitTransformedEdge(builder, 0f, -1f, 0f, 0f, 0f, 1f, rgba, transparent, worldWidth, widthRaw, cap,
							join, style, pickId);
				}
			}
			case SPHERE, POINT -> {
				// Only emit wireframe great circles on empty/wireframe spheres; filled spheres have no geometric edge border.
				if (attributes.isEmpty()) {
					final float centerZ = type == IShape.Type.SPHERE ? 1f : 0f;
					emitUnitCircleRing(builder, 0, centerZ, rgba, transparent, worldWidth, widthRaw, cap, join, style,
							pickId);
					emitUnitCircleRing(builder, 1, centerZ, rgba, transparent, worldWidth, widthRaw, cap, join, style,
							pickId);
					emitUnitCircleRing(builder, 2, centerZ, rgba, transparent, worldWidth, widthRaw, cap, join, style,
							pickId);
				}
			}
			default -> {}
		}
	}

	private void emitUnitSquareRing(final LayerBuilder builder, final float z, final int rgba,
			final boolean transparent, final boolean worldWidth, final float widthRaw, final int cap, final int join,
			final int style, final int pickId) {
		transformLocalPoint(-0.5f, -0.5f, z, 0);
		transformLocalPoint(0.5f, -0.5f, z, 1);
		transformLocalPoint(0.5f, 0.5f, z, 2);
		transformLocalPoint(-0.5f, 0.5f, z, 3);
		emitClosedScratchRing(builder, 4, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
	}

	/** Emits a 24-segment unit circle in plane {@code 0=XY, 1=XZ, 2=YZ} centered at {@code (0, 0, centerZ)}. */
	private void emitUnitCircleRing(final LayerBuilder builder, final int plane, final float centerZ, final int rgba,
			final boolean transparent, final boolean worldWidth, final float widthRaw, final int cap, final int join,
			final int style, final int pickId) {
		final int n = scratchRingX.length;
		final double step = Math.PI * 2.0 / n;
		for (int i = 0; i < n; i++) {
			final float c = (float) Math.cos(i * step);
			final float s = (float) Math.sin(i * step);
			if (plane == 0) {
				transformLocalPoint(c, s, centerZ, i);
			} else if (plane == 1) {
				transformLocalPoint(c, 0f, centerZ + s, i);
			} else {
				transformLocalPoint(0f, c, centerZ + s, i);
			}
		}
		emitClosedScratchRing(builder, n, rgba, transparent, worldWidth, widthRaw, cap, join, style, pickId);
	}

	private void transformLocalPoint(final float lx, final float ly, final float lz, final int index) {
		scratchModel.transformPosition(scratchV0.set(lx, ly, lz));
		scratchRingX[index] = scratchV0.x;
		scratchRingY[index] = scratchV0.y;
		scratchRingZ[index] = scratchV0.z;
	}

	private void emitClosedScratchRing(final LayerBuilder builder, final int count, final int rgba,
			final boolean transparent, final boolean worldWidth, final float widthRaw, final int cap, final int join,
			final int style, final int pickId) {
		float dist = 0f;
		for (int i = 0; i < count; i++) {
			final int prev = (i - 1 + count) % count;
			final int next = (i + 1) % count;
			final int next2 = (i + 2) % count;
			final float ax = scratchRingX[i];
			final float ay = scratchRingY[i];
			final float az = scratchRingZ[i];
			final float bx = scratchRingX[next];
			final float by = scratchRingY[next];
			final float bz = scratchRingZ[next];
			builder.addPolylineSegment(transparent, worldWidth, scratchRingX[prev], scratchRingY[prev],
					scratchRingZ[prev], ax, ay, az, bx, by, bz, scratchRingX[next2], scratchRingY[next2],
					scratchRingZ[next2], rgba, widthRaw, dist, cap, join, style, true, true, pickId);
			final float dx = bx - ax;
			final float dy = by - ay;
			final float dz = bz - az;
			dist += (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
	}

	private void emitTransformedEdge(final LayerBuilder builder, final float x0, final float y0, final float z0,
			final float x1, final float y1, final float z1, final int rgba, final boolean transparent,
			final boolean worldWidth, final float widthRaw, final int cap, final int join, final int style,
			final int pickId) {
		scratchModel.transformPosition(scratchV0.set(x0, y0, z0));
		scratchModel.transformPosition(scratchV1.set(x1, y1, z1));
		builder.addPolylineSegment(transparent, worldWidth, scratchV0.x, scratchV0.y, scratchV0.z, scratchV0.x,
				scratchV0.y, scratchV0.z, scratchV1.x, scratchV1.y, scratchV1.z, scratchV1.x, scratchV1.y, scratchV1.z,
				rgba, widthRaw, 0f, cap, join, style, false, false, pickId);
	}

	private void emitImageQuad(final LayerBuilder builder, final int texId, final int imgW, final int imgH,
			final IDrawingAttributes attributes, final boolean smooth, final int pickId) {
		final IPoint loc = attributes.getLocation();
		final Scaling3D size = attributes.getSize();
		final boolean screenContent = getCoordinateSystem() == LayerCoordinates.SCREEN;
		final float w;
		final float h;
		if (size != null) {
			w = (float) size.getX();
			h = (float) size.getY();
		} else if (screenContent) {
			w = getLayerWidth() > 0 ? getLayerWidth() : imgW;
			h = getLayerHeight() > 0 ? getLayerHeight() : imgH;
		} else {
			w = (float) getEnvWidth();
			h = (float) getEnvHeight();
		}
		// ImageQuads are centered at (x, y, z) to match ImageLayer/AssetDrawer/ImageObject; default null loc to center.
		final float x = loc != null ? (float) loc.getX() : w * 0.5f;
		final float y = loc != null ? (float) -loc.getY() : -h * 0.5f;
		final float z = loc != null ? (float) loc.getZ() : 0f;

		final AxisAngle rot = attributes.getRotation();
		final float rx = rot != null ? (float) rot.getX() : 0f;
		final float ry = rot != null ? (float) -rot.getY() : 0f;
		final float rz = rot != null ? (float) rot.getZ() : 1f;
		final float angleDeg = rot != null ? (float) -rot.getAngle() : 0f;

		final IColor tint = attributes.getColor();
		final int tintRgba = tint != null ? packColor(tint, 1d) : WHITE_RGBA;
		builder.addImageQuad(new LayerPacket.ImageQuad(x, y, z, w, h, angleDeg, rx, ry, rz, texId, tintRgba, 1f,
				smooth, pickId));
	}

	private void emitChartQuad(final LayerBuilder builder, final int texId) {
		// Match LayerObject.addImage & OverlayPass: world-content chart layers are scaled by screenW/worldW and
		// screenH/worldH on the GPU, so emit the quad in world units unless contentCoordinates == SCREEN.
		final boolean screenContent = getCoordinateSystem() == LayerCoordinates.SCREEN;
		final float envW = (float) getEnvWidth();
		final float envH = (float) getEnvHeight();
		final float w = !screenContent && envW > 0f ? envW : Math.max(1, Math.abs(getLayerWidth()));
		final float h = !screenContent && envH > 0f ? envH : Math.max(1, Math.abs(getLayerHeight()));
		builder.addImageQuad(new LayerPacket.ImageQuad(w * 0.5f, -h * 0.5f, 0f, w, h, 0f, 0f, 0f, 1f, texId,
				WHITE_RGBA, 1f, true, 0));
	}

	private void emitGridLines(final LayerBuilder builder, final int columns, final int rows, final IColor lineColor) {
		if (columns <= 0 || rows <= 0 || lineColor == null) return;
		final int rgba = packColor(lineColor, 1d);
		if (rgba == 0) return;
		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final double width = getEnvWidth();
		final double height = getEnvHeight();
		final float dx = (float) (width / columns);
		final float dy = (float) (height / rows);
		for (int c = 0; c <= columns; c++) {
			final float x = c * dx;
			builder.addPolylineSegment(transparent, false, x, 0f, 0f, x, 0f, 0f, x, (float) -height, 0f, x,
					(float) -height, 0f, rgba, 1f, 0f, VertexLayouts.POLYLINE_CAP_FLAT,
					VertexLayouts.POLYLINE_JOIN_MITER, VertexLayouts.POLYLINE_STYLE_SOLID, false, false, 0);
		}
		for (int r = 0; r <= rows; r++) {
			final float y = -(r * dy);
			builder.addPolylineSegment(transparent, false, 0f, y, 0f, 0f, y, 0f, (float) width, y, 0f, (float) width,
					y, 0f, rgba, 1f, 0f, VertexLayouts.POLYLINE_CAP_FLAT, VertexLayouts.POLYLINE_JOIN_MITER,
					VertexLayouts.POLYLINE_STYLE_SOLID, false, false, 0);
		}
	}

	private void encodeFallbackGeometry(final LayerBuilder builder, final Geometry shape,
			final IDrawingAttributes attributes, final int pickId) {
		if (shape instanceof GeometryCollection gc) {
			final int n = gc.getNumGeometries();
			for (int i = 0; i < n; i++) {
				encodeFallbackGeometry(builder, gc.getGeometryN(i), attributes, pickId);
			}
			return;
		}
		if (shape instanceof org.locationtech.jts.geom.Point pt) {
			final Coordinate c = pt.getCoordinate();
			final double z = Double.isNaN(c.z) ? 0d : c.z;
			final double scale = attributes.getSize() != null ? attributes.getSize().getX() : 1d;
			emitSdf2D(builder, true, c.x, c.y, z, scale, scale, 0d, attributes, pickId);
			return;
		}
		if (shape instanceof LineString ls) {
			encodeCoordinateSequencePolyline(builder, ls.getCoordinateSequence(), ls.isClosed(), attributes, pickId);
			return;
		}
		if (shape instanceof Polygon poly) {
			// Full polygon tessellation/extrusion is provided by Task 7's GeometryEncoder.
			final AxisAngle rot = attributes.getRotation();
			final boolean hasRotation = rot != null && rot.getAngle() != 0d;
			if (poly.isRectangle() && poly.getNumInteriorRing() == 0 && (attributes.getDepth() == null
					|| attributes.getDepth() <= 0d) && !hasRotation) {
				final Envelope env = poly.getEnvelopeInternal();
				if (!env.isNull()) {
					final double z = Double.isNaN(poly.getCoordinate().z) ? 0d : poly.getCoordinate().z;
					emitSdf2D(builder, false, env.centre().x, env.centre().y, z, env.getWidth() * 0.5d,
							env.getHeight() * 0.5d, 0d, attributes, pickId);
				}
			} else {
				encodeCoordinateSequencePolyline(builder, poly.getExteriorRing().getCoordinateSequence(), true,
						attributes, pickId);
			}
		}
	}

	private void encodeCoordinateSequencePolyline(final LayerBuilder builder, final CoordinateSequence seq,
			final boolean closed, final IDrawingAttributes attributes, final int pickId) {
		final int count = seq.size();
		if (count < 2) return;
		final IColor color = attributes.getBorder() != null ? attributes.getBorder() : attributes.getColor();
		final int rgba = packColor(color, 1d);
		if (rgba == 0) return;
		final boolean transparent = ((rgba >>> 24) & 0xFF) < 255;
		final float widthPx = attributes.getLineWidth() != null ? attributes.getLineWidth().floatValue() : 1f;

		float dist = 0f;
		final int segCount = count - 1;
		for (int i = 0; i < segCount; i++) {
			final float ax = (float) seq.getX(i);
			final float ay = (float) -seq.getY(i);
			final double rawAz = seq.getZ(i);
			final float az = Double.isNaN(rawAz) ? 0f : (float) rawAz;

			final float bx = (float) seq.getX(i + 1);
			final float by = (float) -seq.getY(i + 1);
			final double rawBz = seq.getZ(i + 1);
			final float bz = Double.isNaN(rawBz) ? 0f : (float) rawBz;

			final boolean hasPrev = i > 0 || (closed && segCount > 1);
			final boolean hasNext = i + 1 < segCount || (closed && segCount > 1);

			final int prevIdx = i > 0 ? i - 1 : Math.max(0, segCount - 1);
			final int nextIdx = i + 1 < segCount ? i + 2 : Math.min(count - 1, 1);

			final float px = hasPrev ? (float) seq.getX(prevIdx) : ax;
			final float py = hasPrev ? (float) -seq.getY(prevIdx) : ay;
			final double rawPz = hasPrev ? seq.getZ(prevIdx) : az;
			final float pz = Double.isNaN(rawPz) ? 0f : (float) rawPz;

			final float nx = hasNext ? (float) seq.getX(nextIdx) : bx;
			final float ny = hasNext ? (float) -seq.getY(nextIdx) : by;
			final double rawNz = hasNext ? seq.getZ(nextIdx) : bz;
			final float nz = Double.isNaN(rawNz) ? 0f : (float) rawNz;

			builder.addPolylineSegment(transparent, false, px, py, pz, ax, ay, az, bx, by, bz, nx, ny, nz, rgba,
					widthPx, dist, gama.ui.display.opengl4.producer.PolylineEncoder.resolveCap(attributes),
					gama.ui.display.opengl4.producer.PolylineEncoder.resolveJoin(attributes),
					gama.ui.display.opengl4.producer.PolylineEncoder.resolveStyle(attributes), hasPrev, hasNext,
					pickId);

			final float dx = bx - ax;
			final float dy = by - ay;
			final float dz = bz - az;
			dist += (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
	}

	private static void buildAssetModelMatrix(final Matrix4f out, final IDrawingAttributes attributes,
			final AxisAngle initRotation, final IEnvelope env, final boolean is2DFile) {
		final IPoint loc = attributes.getLocation();
		final float lx = loc != null ? (float) loc.getX() : 0f;
		final float ly = loc != null ? (float) -loc.getY() : 0f;
		final float lz = loc != null ? (float) loc.getZ() : 0f;
		// Match ResourceDrawer._draw / ObjectDrawer.applyScaling: translate, rotate by draw & init rotations, then
		// apply uniform scale derived from the minimum size/envelope ratio (ignoring degenerate zero envelope axes).
		out.identity().translate(lx, ly, lz);
		applyAssetRotation(out, attributes.getRotation());
		applyAssetRotation(out, initRotation);
		final Scaling3D size = attributes.getSize();
		if (size != null) {
			double factor = 1d;
			if (env != null && !env.isNull()) {
				final boolean in2D = is2DFile || env.isFlat() || size.getZ() == 0d;
				final double w = env.getWidth();
				final double h = env.getHeight();
				final double d = env.getDepth();
				double f = Double.POSITIVE_INFINITY;
				if (w > 1e-9d) f = Math.min(f, size.getX() / w);
				if (h > 1e-9d) f = Math.min(f, size.getY() / h);
				if (!in2D && d > 1e-9d) f = Math.min(f, size.getZ() / d);
				if (Double.isFinite(f) && f > 0d) {
					factor = f;
				}
			} else {
				final double f = size.getZ() > 0d ? Math.min(Math.min(size.getX(), size.getY()), size.getZ())
						: Math.min(size.getX(), size.getY());
				if (Double.isFinite(f) && f > 0d) {
					factor = f;
				}
			}
			if (factor != 1d) {
				out.scale((float) factor, (float) factor, (float) factor);
			}
		}
	}

	private static void applyAssetRotation(final Matrix4f out, final AxisAngle rot) {
		if (rot == null || rot.getAngle() == 0d) return;
		// Match ResourceDrawer.applyRotation: negate angle around the un-negated GL axis.
		float ax = (float) rot.getX();
		float ay = (float) rot.getY();
		float az = (float) rot.getZ();
		final float lenSq = ax * ax + ay * ay + az * az;
		if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
			ax = 0f;
			ay = 0f;
			az = 1f;
		} else if (Math.abs(lenSq - 1f) > 1e-5f) {
			final float invLen = (float) (1d / Math.sqrt(lenSq));
			ax *= invLen;
			ay *= invLen;
			az *= invLen;
		}
		out.rotate((float) Math.toRadians(-rot.getAngle()), ax, ay, az);
	}

	public static void applyRotation(final Matrix4f out, final AxisAngle rot) {
		if (rot == null || rot.getAngle() == 0d) return;
		float ax = (float) rot.getX();
		float ay = (float) -rot.getY();
		float az = (float) rot.getZ();
		final float lenSq = ax * ax + ay * ay + az * az;
		if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
			ax = 0f;
			ay = 0f;
			az = 1f;
		} else if (Math.abs(lenSq - 1f) > 1e-5f) {
			final float invLen = (float) (1d / Math.sqrt(lenSq));
			ax *= invLen;
			ay *= invLen;
			az *= invLen;
		}
		out.rotate((float) Math.toRadians(-rot.getAngle()), ax, ay, az);
	}

	private static boolean isRotatedOutOfPlane(final AxisAngle rot) {
		if (rot == null || rot.getAngle() == 0d) return false;
		return Math.abs(rot.getX()) > 1e-6d || Math.abs(rot.getY()) > 1e-6d;
	}

	public static int buildInstanceFlags(final IDrawingAttributes attributes, final int texId,
			final boolean transparent) {
		int flags = 0;
		if (attributes.isLighting()) {
			flags |= VertexLayouts.FLAG_LIT;
		}
		// Match merged-mesh shadow behavior: opaque geometry casts shadows whenever cast_shadow is true.
		if (!transparent && attributes.isCastShadow()) {
			flags |= VertexLayouts.FLAG_CAST_SHADOW;
		}
		if (attributes.isSelected()) flags |= VertexLayouts.FLAG_SELECTED;
		if (texId > 0) flags |= VertexLayouts.FLAG_TEXTURED;
		return flags;
	}

	private static int builtInMeshFor(final IShape.Type type) {
		return switch (type) {
			case SPHERE -> MeshLibrary.MESH_SPHERE;
			case CUBE, BOX -> MeshLibrary.MESH_CUBE;
			case CYLINDER, LINECYLINDER -> MeshLibrary.MESH_CYLINDER;
			case CONE -> MeshLibrary.MESH_CONE;
			case PYRAMID -> MeshLibrary.MESH_PYRAMID;
			case POINT -> MeshLibrary.MESH_POINT;
			case SQUARE -> MeshLibrary.MESH_SQUARE;
			case CIRCLE -> MeshLibrary.MESH_CIRCLE;
			case ROUNDED -> MeshLibrary.MESH_ROUNDED;
			case TEAPOT -> MeshLibrary.MESH_TEAPOT;
			default -> MeshLibrary.MESH_NONE;
		};
	}
}
