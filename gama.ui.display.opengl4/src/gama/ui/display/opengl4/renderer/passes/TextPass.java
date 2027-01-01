/*******************************************************************************************************
 *
 * TextPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.StreamingRingBuffer;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * High-volume OpenGL 4.1 Core text renderer backed by a lazily populated {@code 1024×1024 GL_R8} signed-distance-field
 * (SDF) glyph atlas generated via an O(W×H) 2-pass Felzenszwalb/Huttenlocher squared Euclidean distance transform.
 *
 * <p>
 * Flat perspective, billboard world-anchored, grid-cell, and screen-space overlay strings are batched into single
 * instanced draw calls through {@link StreamingRingBuffer} (always flushed before draw). {@code #adaptive} text
 * resolves contrast directly on the GPU against a snapshot of the pre-text scene color buffer with zero
 * {@code glReadPixels} calls. 3D extruded ({@code depth > 0}) and wireframe text allocate tessellated outlines lazily
 * in an 8 MiB LRU cache of {@link GPUMemoryArena.ArenaSlice} entries—allocating zero bytes for flat-only scenes.
 * </p>
 *
 * <p>
 * Zero {@code gama.ui.display.opengl.*}, {@code IScope}, {@code IAgent}, {@code ILayer}, {@code org.eclipse.swt.*},
 * or {@code glGet*} references exist in this class.
 * </p>
 */
public final class TextPass implements GL4RenderGraph.LayeredPass {

	private static final int QUAD_VERTEX_COUNT = 6;
	private static final int TEX_UNIT_ATLAS = 0;
	private static final int TEX_UNIT_SCENE = 1;
	private static final int TEX_UNIT_SHADOW = 3;

	/** Per-glyph instance stride: 18 floats/uints (72 bytes). */
	private static final int GLYPH_STRIDE_FLOATS = 18;
	private static final int GLYPH_STRIDE_BYTES = GLYPH_STRIDE_FLOATS * Float.BYTES;

	/** Vertex attribute locations matching {@code text_sdf.vert}. */
	private static final int ATTR_POS_FLAGS = 0;
	private static final int ATTR_AXIS_X_HALO = 1;
	private static final int ATTR_AXIS_Y_RES = 2;
	private static final int ATTR_UV_RECT = 3;
	private static final int ATTR_COLORS = 4;

	/** Flag bits matching {@code text_sdf.vert} / {@code text_sdf.frag} (clear of 24-bit pick ID). */
	private static final int TEXT_FLAG_BILLBOARD = 1 << 24;
	private static final int TEXT_FLAG_ADAPTIVE = 1 << 25;
	private static final int TEXT_FLAG_SCREEN_SPACE = 1 << 26;
	private static final int TEXT_FLAG_HAS_HALO = 1 << 27;

	/** SDF glyph atlas configuration (1024×1024 GL_R8 = 1 MiB VRAM). */
	private static final int ATLAS_SIZE = 1024;
	private static final float RASTER_PX = 48f;
	private static final int SDF_SPREAD_PX = 8;
	private static final int TILE_MARGIN = 1;
	private static final float INV_RASTER_PX = 1f / RASTER_PX;
	private static final float INV_ATLAS_SIZE = 1f / ATLAS_SIZE;

	/** Maximum retained GPU memory budget for lazy 3D extruded/wireframe outlines (8 MiB). */
	private static final long MAX_EXTRUDE_CACHE_BYTES = 8L * 1024L * 1024L;
	private static final int MAX_EXTRUDE_CACHE_ENTRIES = 256;

	/** Sentinels for Felzenszwalb 1D squared Euclidean distance transform (avoids INF - INF NaN). */
	private static final float EDT_INF = 1e10f;
	private static final float EDT_INF_THRESHOLD = 1e9f;

	private static final int[] MAIN_DRAW_BUFFERS = { GL.GL_COLOR_ATTACHMENT0, GL2ES3.GL_COLOR_ATTACHMENT1,
			GL2ES3.GL_COLOR_ATTACHMENT2 };
	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };
	private static final AffineTransform Y_FLIP = AffineTransform.getScaleInstance(1.0, -1.0);
	private static final FontRenderContext GLYPH_FRC = new FontRenderContext(new AffineTransform(), true, true);
	private static final double OUTLINE_FLATNESS = 0.05;
	private static final double CONTOUR_EPS = 1e-6;

	private record GlyphKey(String familyKey, int styleFlags, int codePoint) {
	}

	private record GlyphEntry(boolean hasInk, float u0, float v0, float uW, float vH, float leftEm, float bottomEm,
			float widthEm, float heightEm, float inkMinXEm, float inkMaxXEm, float inkMinYEm, float inkMaxYEm,
			float advanceEm) {
	}

	private record GlyphMetrics(boolean hasInk, float inkMinXEm, float inkMaxXEm, float inkMinYEm, float inkMaxYEm,
			float advanceEm) {
	}

	private record ExtrudeKey(String familyKey, int styleFlags, float sizePt, String text, float depth,
			boolean wireframe) {
	}

	private static final class ExtrudeEntry {
		final GPUMemoryArena.ArenaSlice slice;
		final float minX;
		final float maxX;
		final float minY;
		final float maxY;
		final boolean wireframe;
		final long bytes;

		ExtrudeEntry(final GPUMemoryArena.ArenaSlice slice, final float minX, final float maxX, final float minY,
				final float maxY, final boolean wireframe) {
			this.slice = slice;
			this.minX = minX;
			this.maxX = maxX;
			this.minY = minY;
			this.maxY = maxY;
			this.wireframe = wireframe;
			this.bytes = slice != null ? slice.byteSize() : 0L;
		}
	}

	private GL4StateTracker stateTracker;
	private GPUMemoryArena lastArena;
	private ShaderLibrary.Program sdfProgram;
	private ShaderLibrary.Program sceneMergedProgram;

	private int vao;
	private int atlasTex;
	private int dummyWhiteTex;
	private int dummyShadowTex;
	private int adaptiveSnapshotTex;
	private int adaptiveSnapW;
	private int adaptiveSnapH;
	private int currentSceneSnapshotTex;
	private boolean currentSnapshotReady;
	private boolean currentScreenOverlayPass;
	private boolean currentResolvedTarget;
	private boolean initialized;

	// Shelf-packed atlas cursor state.
	private int shelfX;
	private int shelfY;
	private int shelfHeight;
	private final Map<GlyphKey, GlyphEntry> glyphCache = new HashMap<>(256);

	// Lazily populated bundled TTF fonts (4 styles each for Poppins and JetBrainsMonoNL) + JDK logical fallbacks.
	private final Font[] poppinsFonts = new Font[4];
	private final Font[] jetbrainsFonts = new Font[4];
	private final boolean[] poppinsLoaded = new boolean[4];
	private final boolean[] jetbrainsLoaded = new boolean[4];
	private final Font[] logicalFonts = new Font[8];
	private final Map<String, Font> fontCache = new HashMap<>(32);
	private final Map<GlyphKey, GlyphMetrics> glyphMetricsCache = new LinkedHashMap<>(256, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(final Map.Entry<GlyphKey, GlyphMetrics> eldest) {
			return size() > 4096;
		}
	};

	// Small reusable glyph rasterization and EDT scratch arrays (allocated lazily on first glyph miss).
	private BufferedImage rasterImg;
	private Graphics2D rasterG2d;
	private byte[] tileOutBytes;
	private ByteBuffer tileUploadBuf;
	private float[] edtOuter;
	private float[] edtInner;
	private float[] edtRowF;
	private float[] edtRowD;
	private int[] edtV;
	private float[] edtZ;

	// Reusable per-batch instance staging array.
	private float[] batchData = new float[256 * GLYPH_STRIDE_FLOATS];
	private int batchGlyphCount;
	private boolean batchHasAdaptive;
	private final List<LayerPacket.TextCommand> deferredExtruded = new ArrayList<>();
	private final List<Float> deferredExtrudeAlphas = new ArrayList<>();

	// Lazy 3D extruded / wireframe outline LRU cache (0 bytes allocated until depth > 0 or wireframe is used).
	private LinkedHashMap<ExtrudeKey, ExtrudeEntry> extrudeCache;
	private long extrudeCacheBytes;

	// Reusable math objects.
	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix3f layerNormalMat = new Matrix3f();
	private final Matrix4f extrudeModel = new Matrix4f();
	private final Matrix3f extrudeNormalMat = new Matrix3f();
	private final Quaternionf rotQuat = new Quaternionf();
	private final Vector3f scratchBl = new Vector3f();
	private final Vector3f scratchAx = new Vector3f();
	private final Vector3f scratchAy = new Vector3f();
	private final int[] singleId = new int[1];

	/** Compiles {@code text_sdf}, allocates the {@code 1024×1024 GL_R8} glyph atlas, and creates the instanced VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		sdfProgram = shaders.getOrLoad(gl, "text_sdf", "text_sdf.vert", "text_sdf.frag");
		state.bindProgram(sdfProgram.id());
		sdfProgram.setInt(gl, "uSdfAtlas", TEX_UNIT_ATLAS);
		sdfProgram.setInt(gl, "uSceneColor", TEX_UNIT_SCENE);
		state.bindProgram(0);

		atlasTex = createR8AtlasTexture(gl, state);
		dummyWhiteTex = createDummyWhiteTexture(gl, state);

		gl.glGenVertexArrays(1, singleId, 0);
		vao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass) {
		renderInternal(ctx, transparentPass, false, null);
	}

	@Override
	public void renderLayer(final GL4RenderGraph.RenderContext ctx, final GPULayer layer) {
		if (ctx == null || layer == null || !hasAnyText(layer)) return;
		renderInternal(ctx, false, false, layer);
	}

	/**
	 * Renders transparent world-space text directly onto {@code resolvedFbo} attachment 0 (depth-tested against
	 * {@code resolvedDepthTex}) after {@code WboitPass}, ensuring {@code #adaptive} background sampling copies from
	 * the already-composited resolved buffer rather than re-resolving MSAA {@code mainFbo}.
	 */
	public void renderResolvedTransparent(final GL4RenderGraph.RenderContext ctx) {
		renderInternal(ctx, true, true, null);
	}

	private static boolean hasAnyText(final GPULayer layer) {
		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return false;
		for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
			final LayerPacket.TextCommand[] texts = slice.texts();
			if (texts != null && texts.length > 0) return true;
		}
		return false;
	}

	private void renderInternal(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass,
			final boolean resolvedTarget, final GPULayer singleLayer) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}
		lastArena = ctx.arena();

		final FrameDescriptor frame = ctx.frame();
		if (frame == null) return;
		final boolean mapOrder = frame.mapOrder();
		if (mapOrder && transparentPass) return;

		final List<GPULayer> layers = singleLayer != null ? null : ctx.scene().getVisibleWorldLayers();
		final int layerCount = singleLayer != null ? 1 : layers.size();
		if (layerCount == 0) return;

		final float ppmu = computePixelsPerModelUnit(ctx, frame);
		final float dpiScale = Math.max(1f, ctx.dpiScale());
		currentSceneSnapshotTex = 0;
		currentSnapshotReady = false;
		currentScreenOverlayPass = false;
		currentResolvedTarget = resolvedTarget;

		final boolean restoreCull = !mapOrder && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		// Keep depth write off for SDF text quads so transparent padding corners never clip adjacent glyphs.
		if (mapOrder) {
			state.setDepth(false, false, GL.GL_LEQUAL);
		} else {
			state.setDepth(true, false, GL.GL_LEQUAL);
		}
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
		gl.glDisablei(GL.GL_BLEND, 1);
		gl.glDisablei(GL.GL_BLEND, 2);

		try {
			for (int layerIdx = 0; layerIdx < layerCount; layerIdx++) {
				final GPULayer layer = singleLayer != null ? singleLayer : layers.get(layerIdx);
				final LayerDescriptor desc = layer.getDescriptor();
				if (!desc.visible() || desc.alpha() <= 0.01f) continue;

				final boolean layerTranslucent = desc.alpha() < 0.9999f;
				computeLayerTransform(desc, frame.worldWidth(), frame.worldHeight(), layerModel, layerNormalMat);
				final float zOffset = frame.zFightingEnabled() && !mapOrder
						? desc.order() * frame.zFactor() * Math.max(1f, frame.maxEnvDim()) * 1e-3f : 0f;

				final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
				int sliceIdx = 0;
				for (final GPULayer.UploadedSlice slice : slices) {
					final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
					final float effectiveAlpha = desc.alpha() * fadeAlpha;
					if (effectiveAlpha <= 0.01f) continue;

					final boolean sliceTranslucent = layerTranslucent || fadeAlpha < 0.9999f;
					if (!mapOrder && !transparentPass && sliceTranslucent) continue;

					final LayerPacket.TextCommand[] texts = slice.texts();
					if (texts == null || texts.length == 0) continue;

					batchGlyphCount = 0;
					batchHasAdaptive = false;
					deferredExtruded.clear();
					deferredExtrudeAlphas.clear();
					boolean layerUboUploaded = false;

					for (int i = 0; i < texts.length; i++) {
						final LayerPacket.TextCommand cmd = texts[i];
						if (cmd == null || cmd.text() == null || cmd.text().isEmpty()) continue;

						final int fillA = (cmd.rgba() >>> 24) & 0xFF;
						final int haloA = (cmd.haloRgba() >>> 24) & 0xFF;
						final int borderA = (cmd.borderRgba() >>> 24) & 0xFF;
						final boolean isExtruded = cmd.depth() > 0f || cmd.wireframe();
						final boolean cmdTranslucent = !cmd.adaptiveColor() && (isExtruded
								? (cmd.wireframe() && borderA > 0 ? borderA : fillA) < 255
								: (fillA < 255 || (cmd.haloWidthPx() > 0f && haloA > 0 && haloA < 255)));
						if (!shouldDrawCommand(cmdTranslucent, mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}

						if (isExtruded) {
							deferredExtruded.add(cmd);
							deferredExtrudeAlphas.add(effectiveAlpha);
							continue;
						}

						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}
						appendCommandGlyphs(ctx, cmd, false, 0f, 0f, ppmu, dpiScale, desc.layerId(), effectiveAlpha,
								zOffset);
					}

					if (batchGlyphCount > 0) {
						flushGlyphBatch(ctx, layerUboUploaded, desc.layerId(), effectiveAlpha, zOffset);
					}

					if (!deferredExtruded.isEmpty()) {
						renderExtrudedBatch(ctx, desc, zOffset, mapOrder, transparentPass);
						// Restore SDF GL state for subsequent layers.
						state.setPolygonMode(GL2GL3.GL_FILL);
						state.setCull(false, GL.GL_BACK, GL.GL_CCW);
						state.setDepth(!mapOrder, false, GL.GL_LEQUAL);
						state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
								GL.GL_ONE_MINUS_SRC_ALPHA);
						gl.glDisablei(GL.GL_BLEND, 1);
						gl.glDisablei(GL.GL_BLEND, 2);
					}
				}
			}
		} finally {
			gl.glEnablei(GL.GL_BLEND, 1);
			gl.glEnablei(GL.GL_BLEND, 2);
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	/**
	 * Renders all {@link LayerPacket.TextCommand} entries inside a screen-space overlay {@link GPULayer} using the
	 * shared SDF glyph atlas batcher. Intended for {@code OverlayPass} (Task 12) after {@code resolveMainToTextures}.
	 *
	 * @param ctx
	 *            current frame render context (with {@code resolvedFbo} color attachment 0 active)
	 * @param layer
	 *            screen-space layer whose text commands are drawn relative to {@code (screenX, screenY)}
	 */
	public void renderScreenTexts(final GL4RenderGraph.RenderContext ctx, final GPULayer layer) {
		if (ctx == null || layer == null) return;
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}
		lastArena = ctx.arena();

		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return;

		final float originX = desc.screenX();
		final float originY = desc.screenY();
		final float dpiScale = Math.max(1f, ctx.dpiScale());
		currentSceneSnapshotTex = 0;
		currentSnapshotReady = false;
		currentScreenOverlayPass = true;
		currentResolvedTarget = false;

		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);

		layerModel.identity();
		layerNormalMat.identity();

		final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
		int sliceIdx = 0;
		for (final GPULayer.UploadedSlice slice : slices) {
			final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
			final float effectiveAlpha = desc.alpha() * fadeAlpha;
			if (effectiveAlpha <= 0.01f) continue;

			final LayerPacket.TextCommand[] texts = slice.texts();
			if (texts == null || texts.length == 0) continue;

			batchGlyphCount = 0;
			batchHasAdaptive = false;
			boolean layerUboUploaded = false;

			for (int i = 0; i < texts.length; i++) {
				final LayerPacket.TextCommand cmd = texts[i];
				if (cmd == null || cmd.text() == null || cmd.text().isEmpty()) continue;

				if (!layerUboUploaded) {
					ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, 0f,
							desc.layerId(), 0);
					layerUboUploaded = true;
				}
				appendCommandGlyphs(ctx, cmd, true, originX, originY, 1f, dpiScale, desc.layerId(), effectiveAlpha, 0f);
			}

			if (batchGlyphCount > 0) {
				flushGlyphBatch(ctx, layerUboUploaded, desc.layerId(), effectiveAlpha, 0f);
			}
		}
	}

	/**
	 * Renders a single HUD string (such as the FPS counter or keystone corner labels) at top-down logical pixel
	 * coordinates {@code (x, y)} (ink top-left) using the shared SDF glyph atlas.
	 *
	 * @param ctx
	 *            current frame render context (with {@code resolvedFbo} color attachment 0 active)
	 * @param text
	 *            string to draw
	 * @param x
	 *            top-left logical X coordinate in pixels
	 * @param y
	 *            top-left logical Y coordinate in pixels
	 * @param rgba
	 *            packed little-endian RGBA8 color
	 * @param fontSizePt
	 *            font size in logical points
	 */
	public void renderHudText(final GL4RenderGraph.RenderContext ctx, final String text, final float x, final float y,
			final int rgba, final float fontSizePt) {
		if (ctx == null || text == null || text.isEmpty() || rgba == 0) return;
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}
		lastArena = ctx.arena();

		currentSceneSnapshotTex = 0;
		currentSnapshotReady = false;
		currentScreenOverlayPass = true;
		currentResolvedTarget = false;

		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);

		layerModel.identity();
		layerNormalMat.identity();
		ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, 1f, 0f, LayerDescriptor.ID_HUD, 0);

		batchGlyphCount = 0;
		batchHasAdaptive = false;
		final LayerPacket.TextCommand cmd = new LayerPacket.TextCommand(text, x, y, 0f, 0f, 1f, 0f, 0f, 0f, 1f,
				new LayerPacket.FontSpec("JetBrainsMonoNL", 0, Math.max(1f, fontSizePt)), rgba, 0, 0f, 0f, false,
				false, false, 0, 0);
		appendCommandGlyphs(ctx, cmd, true, 0f, 0f, 1f, Math.max(1f, ctx.dpiScale()), LayerDescriptor.ID_HUD, 1f, 0f);
		if (batchGlyphCount > 0) {
			flushGlyphBatch(ctx, true, LayerDescriptor.ID_HUD, 1f, 0f);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		if (lastArena != null && extrudeCache != null) {
			for (final ExtrudeEntry entry : extrudeCache.values()) {
				if (entry.slice != null) {
					lastArena.free(entry.slice);
				}
			}
		}
		if (extrudeCache != null) {
			extrudeCache.clear();
			extrudeCache = null;
		}
		extrudeCacheBytes = 0L;

		if (gl != null) {
			if (vao != 0) {
				singleId[0] = vao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			deleteTexture(gl, atlasTex);
			deleteTexture(gl, dummyWhiteTex);
			deleteTexture(gl, dummyShadowTex);
			deleteTexture(gl, adaptiveSnapshotTex);
		}
		if (rasterG2d != null) {
			rasterG2d.dispose();
			rasterG2d = null;
		}
		rasterImg = null;
		tileOutBytes = null;
		tileUploadBuf = null;
		edtOuter = edtInner = edtRowF = edtRowD = null;
		edtV = null;
		edtZ = null;
		vao = 0;
		atlasTex = 0;
		dummyWhiteTex = 0;
		dummyShadowTex = 0;
		adaptiveSnapshotTex = 0;
		adaptiveSnapW = 0;
		adaptiveSnapH = 0;
		shelfX = 0;
		shelfY = 0;
		shelfHeight = 0;
		glyphCache.clear();
		glyphMetricsCache.clear();
		Arrays.fill(logicalFonts, null);
		fontCache.clear();
		sdfProgram = null;
		sceneMergedProgram = null;
		stateTracker = null;
		lastArena = null;
		initialized = false;
	}

	// -------------------------------------------------------------------------
	// Glyph batching & SDF atlas submission
	// -------------------------------------------------------------------------

	private void appendCommandGlyphs(final GL4RenderGraph.RenderContext ctx, final LayerPacket.TextCommand cmd,
			final boolean screenSpace, final float screenOffX, final float screenOffY, final float ppmu,
			final float dpiScale, final int layerId, final float effectiveAlpha, final float zOffset) {
		final String text = cmd.text();
		final LayerPacket.FontSpec spec = cmd.font();
		final String rawFamily = spec != null && spec.family() != null ? spec.family() : "Default";
		final int styleFlags = spec != null ? spec.styleFlags() : 0;
		final float sizePt = spec != null ? Math.max(1f, spec.sizePt()) : 12f;
		// Only built-in HUD badges default to monospace; model overlay text defaults to proportional sans-serif
		// matching Java2D and legacy OpenGL so legends and UI labels do not overflow onto adjacent elements.
		final boolean hudDefault = layerId == LayerDescriptor.ID_HUD;
		final String familyKey = normalizeFamilyKey(rawFamily, hudDefault);

		final boolean billboard = !screenSpace && !cmd.perspective();
		final float scale = (screenSpace || billboard) ? sizePt : sizePt / ppmu;

		final boolean hasHalo = cmd.haloWidthPx() > 0f && ((cmd.haloRgba() >>> 24) & 0xFF) > 0;
		int flags = cmd.pickId() & VertexLayouts.PICK_ID_MASK;
		if (screenSpace) flags |= TEXT_FLAG_SCREEN_SPACE;
		else if (billboard) flags |= TEXT_FLAG_BILLBOARD;
		if (cmd.adaptiveColor()) flags |= TEXT_FLAG_ADAPTIVE;
		if (hasHalo) flags |= TEXT_FLAG_HAS_HALO;

		final float haloPx = hasHalo ? cmd.haloWidthPx() * dpiScale : 0f;
		final float rgbaBits = Float.intBitsToFloat(cmd.rgba());
		final float haloBits = Float.intBitsToFloat(cmd.haloRgba());
		final float flagsBits = Float.intBitsToFloat(flags);

		// Pass 1: measure total ink bounds in em space from GlyphVector metrics without touching the GPU atlas.
		float minX = Float.POSITIVE_INFINITY;
		float maxX = Float.NEGATIVE_INFINITY;
		float minY = Float.POSITIVE_INFINITY;
		float maxY = Float.NEGATIVE_INFINITY;
		boolean anyInk = false;
		float penX = 0f;

		for (int i = 0; i < text.length();) {
			final int cp = text.codePointAt(i);
			i += Character.charCount(cp);

			final GlyphKey key = new GlyphKey(familyKey, styleFlags, cp);
			final GlyphEntry cached = glyphCache.get(key);
			final boolean hasInk;
			final float inkMinXEm, inkMaxXEm, inkMinYEm, inkMaxYEm, advanceEm;
			if (cached != null) {
				hasInk = cached.hasInk();
				inkMinXEm = cached.inkMinXEm();
				inkMaxXEm = cached.inkMaxXEm();
				inkMinYEm = cached.inkMinYEm();
				inkMaxYEm = cached.inkMaxYEm();
				advanceEm = cached.advanceEm();
			} else {
				final GlyphMetrics m = getOrMeasureGlyph(key, rawFamily, familyKey, styleFlags, hudDefault, cp);
				hasInk = m.hasInk();
				inkMinXEm = m.inkMinXEm();
				inkMaxXEm = m.inkMaxXEm();
				inkMinYEm = m.inkMinYEm();
				inkMaxYEm = m.inkMaxYEm();
				advanceEm = m.advanceEm();
			}

			if (hasInk) {
				final float gx0 = penX + inkMinXEm;
				final float gx1 = penX + inkMaxXEm;
				if (gx0 < minX) minX = gx0;
				if (gx1 > maxX) maxX = gx1;
				if (inkMinYEm < minY) minY = inkMinYEm;
				if (inkMaxYEm > maxY) maxY = inkMaxYEm;
				anyInk = true;
			}
			penX += advanceEm;
		}

		if (!anyInk) return;

		final float shiftX = -minX - (maxX - minX) * cmd.anchorX();
		final float shiftY = -minY - (maxY - minY) * cmd.anchorY();

		final boolean hasRot = cmd.rotAngleDeg() != 0f;
		float cosR = 1f;
		float sinR = 0f;
		if (hasRot) {
			if (screenSpace || billboard) {
				final double rad = Math.toRadians(cmd.rotAngleDeg());
				cosR = (float) Math.cos(rad);
				sinR = (float) Math.sin(rad);
			} else {
				float ax = cmd.rotAxisX();
				float ay = cmd.rotAxisY();
				float az = cmd.rotAxisZ();
				final float lenSq = ax * ax + ay * ay + az * az;
				if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
					ax = 0f;
					ay = 0f;
					az = 1f;
				} else if (Math.abs(lenSq - 1f) > 1e-5f) {
					final float inv = (float) (1.0 / Math.sqrt(lenSq));
					ax *= inv;
					ay *= inv;
					az *= inv;
				}
				rotQuat.fromAxisAngleRad(ax, ay, az, (float) Math.toRadians(cmd.rotAngleDeg()));
			}
		}

		// Pass 2: allocate SDF atlas tiles and emit quads; flush and reset the atlas whenever a tile overflows it.
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		penX = 0f;
		for (int i = 0; i < text.length();) {
			final int cp = text.codePointAt(i);
			i += Character.charCount(cp);

			final GlyphKey key = new GlyphKey(familyKey, styleFlags, cp);
			GlyphEntry g = glyphCache.get(key);
			if (g == null) {
				g = ensureGlyphTile(gl, state, rawFamily, familyKey, styleFlags, hudDefault, cp);
				if (g == null) {
					if (batchGlyphCount > 0) {
						flushGlyphBatch(ctx, true, layerId, effectiveAlpha, zOffset);
					}
					resetAtlas();
					g = ensureGlyphTile(gl, state, rawFamily, familyKey, styleFlags, hudDefault, cp);
				}
				if (g != null) {
					glyphCache.put(key, g);
				}
			}
			if (g == null) continue;

			if (g.hasInk()) {
				if (cmd.adaptiveColor()) {
					batchHasAdaptive = true;
				}
				ensureBatchCapacity(batchGlyphCount + 1);
				emitGlyphQuad(cmd, g, penX, shiftX, shiftY, scale, screenSpace, billboard, screenOffX, screenOffY,
						hasRot, cosR, sinR, flagsBits, haloPx, rgbaBits, haloBits);
			}
			penX += g.advanceEm();
		}
	}

	private void emitGlyphQuad(final LayerPacket.TextCommand cmd, final GlyphEntry g, final float gPen,
			final float shiftX, final float shiftY, final float scale, final boolean screenSpace,
			final boolean billboard, final float screenOffX, final float screenOffY, final boolean hasRot,
			final float cosR, final float sinR, final float flagsBits, final float haloPx, final float rgbaBits,
			final float haloBits) {
		final float gw = g.widthEm() * scale;
		final float gh = g.heightEm() * scale;
		final int base = batchGlyphCount * GLYPH_STRIDE_FLOATS;

		if (screenSpace) {
			// Top-down logical pixels (+Y down): bottom-left has larger Y than top-left.
			final float lx = (gPen + shiftX + g.leftEm()) * scale;
			final float ly = -(shiftY + g.bottomEm()) * scale;
			final float rLx = hasRot ? lx * cosR - ly * sinR : lx;
			final float rLy = hasRot ? lx * sinR + ly * cosR : ly;
			final float axX = hasRot ? gw * cosR : gw;
			final float axY = hasRot ? gw * sinR : 0f;
			final float ayX = hasRot ? gh * sinR : 0f;
			final float ayY = hasRot ? -gh * cosR : -gh;

			batchData[base] = screenOffX + cmd.x() + rLx;
			batchData[base + 1] = screenOffY + cmd.y() + rLy;
			batchData[base + 2] = 0f;
			batchData[base + 3] = flagsBits;

			batchData[base + 4] = axX;
			batchData[base + 5] = axY;
			batchData[base + 6] = 0f;
			batchData[base + 7] = haloPx;

			batchData[base + 8] = ayX;
			batchData[base + 9] = ayY;
			batchData[base + 10] = 0f;
			batchData[base + 11] = 0f;
		} else if (billboard) {
			// World anchor in aPosFlags.xyz; logical-pixel offsets packed into aAxisX.z / aAxisY.z.
			final float ox = (gPen + shiftX + g.leftEm()) * scale;
			final float oy = (shiftY + g.bottomEm()) * scale;
			final float rOx = hasRot ? ox * cosR - oy * sinR : ox;
			final float rOy = hasRot ? ox * sinR + oy * cosR : oy;
			final float axX = hasRot ? gw * cosR : gw;
			final float axY = hasRot ? gw * sinR : 0f;
			final float ayX = hasRot ? -gh * sinR : 0f;
			final float ayY = hasRot ? gh * cosR : gh;

			batchData[base] = cmd.x();
			batchData[base + 1] = cmd.y();
			batchData[base + 2] = cmd.z();
			batchData[base + 3] = flagsBits;

			batchData[base + 4] = axX;
			batchData[base + 5] = axY;
			batchData[base + 6] = rOx;
			batchData[base + 7] = haloPx;

			batchData[base + 8] = ayX;
			batchData[base + 9] = ayY;
			batchData[base + 10] = rOy;
			batchData[base + 11] = 0f;
		} else {
			scratchBl.set((gPen + shiftX + g.leftEm()) * scale, (shiftY + g.bottomEm()) * scale, 0f);
			scratchAx.set(gw, 0f, 0f);
			scratchAy.set(0f, gh, 0f);
			if (hasRot) {
				rotQuat.transform(scratchBl);
				rotQuat.transform(scratchAx);
				rotQuat.transform(scratchAy);
			}

			batchData[base] = cmd.x() + scratchBl.x;
			batchData[base + 1] = cmd.y() + scratchBl.y;
			batchData[base + 2] = cmd.z() + scratchBl.z;
			batchData[base + 3] = flagsBits;

			batchData[base + 4] = scratchAx.x;
			batchData[base + 5] = scratchAx.y;
			batchData[base + 6] = scratchAx.z;
			batchData[base + 7] = haloPx;

			batchData[base + 8] = scratchAy.x;
			batchData[base + 9] = scratchAy.y;
			batchData[base + 10] = scratchAy.z;
			batchData[base + 11] = 0f;
		}

		batchData[base + 12] = g.u0();
		batchData[base + 13] = g.v0();
		batchData[base + 14] = g.uW();
		batchData[base + 15] = g.vH();
		batchData[base + 16] = rgbaBits;
		batchData[base + 17] = haloBits;
		batchGlyphCount++;
	}

	private void flushGlyphBatch(final GL4RenderGraph.RenderContext ctx, final boolean layerUboUploaded,
			final int layerId, final float effectiveAlpha, final float zOffset) {
		if (batchGlyphCount <= 0) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final StreamingRingBuffer ring = ctx.ring();

		int sceneColorTex = dummyWhiteTex;
		if (batchHasAdaptive) {
			if (!currentSnapshotReady) {
				currentSceneSnapshotTex = acquireSceneSnapshot(gl, state, ctx.framebuffers(),
						ctx.framebuffers().getMainWidth(), ctx.framebuffers().getMainHeight(),
						currentScreenOverlayPass);
				currentSnapshotReady = true;
			}
			sceneColorTex = currentSceneSnapshotTex;
		}

		if (!layerUboUploaded) {
			ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset, layerId, 0);
		}

		final int maxRingGlyphs = StreamingRingBuffer.MAX_SLOT_BYTES / GLYPH_STRIDE_BYTES;
		int offsetGlyph = 0;
		while (offsetGlyph < batchGlyphCount) {
			final int chunkGlyphs = Math.min(batchGlyphCount - offsetGlyph, maxRingGlyphs);
			final int floatCount = chunkGlyphs * GLYPH_STRIDE_FLOATS;
			final int byteLen = chunkGlyphs * GLYPH_STRIDE_BYTES;

			final StreamingRingBuffer.StreamSlice slice = ring.reserve(byteLen, 16);
			slice.mappedSlice().asFloatBuffer().put(batchData, offsetGlyph * GLYPH_STRIDE_FLOATS, floatCount);
			// Mandatory for OpenGL 4.1 Core: unmap before issuing any draw reading from the streaming VBO.
			ring.flush();

			state.bindProgram(sdfProgram.id());
			state.bindVao(vao);
			state.bindTexture(TEX_UNIT_ATLAS, GL.GL_TEXTURE_2D, atlasTex);
			state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, sceneColorTex != 0 ? sceneColorTex : dummyWhiteTex);

			configureSdfTextVao(gl, slice.vbo(), slice.byteOffset());
			gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, chunkGlyphs);
			ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.TEXT, chunkGlyphs);

			offsetGlyph += chunkGlyphs;
		}
		batchGlyphCount = 0;
		batchHasAdaptive = false;
	}

	private static void configureSdfTextVao(final GL4 gl, final int vbo, final long baseOffset) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vbo);

		gl.glEnableVertexAttribArray(ATTR_POS_FLAGS);
		gl.glVertexAttribPointer(ATTR_POS_FLAGS, 4, GL.GL_FLOAT, false, GLYPH_STRIDE_BYTES, baseOffset);
		gl.glVertexAttribDivisor(ATTR_POS_FLAGS, 1);

		gl.glEnableVertexAttribArray(ATTR_AXIS_X_HALO);
		gl.glVertexAttribPointer(ATTR_AXIS_X_HALO, 4, GL.GL_FLOAT, false, GLYPH_STRIDE_BYTES, baseOffset + 16L);
		gl.glVertexAttribDivisor(ATTR_AXIS_X_HALO, 1);

		gl.glEnableVertexAttribArray(ATTR_AXIS_Y_RES);
		gl.glVertexAttribPointer(ATTR_AXIS_Y_RES, 4, GL.GL_FLOAT, false, GLYPH_STRIDE_BYTES, baseOffset + 32L);
		gl.glVertexAttribDivisor(ATTR_AXIS_Y_RES, 1);

		gl.glEnableVertexAttribArray(ATTR_UV_RECT);
		gl.glVertexAttribPointer(ATTR_UV_RECT, 4, GL.GL_FLOAT, false, GLYPH_STRIDE_BYTES, baseOffset + 48L);
		gl.glVertexAttribDivisor(ATTR_UV_RECT, 1);

		gl.glEnableVertexAttribArray(ATTR_COLORS);
		gl.glVertexAttribIPointer(ATTR_COLORS, 2, GL.GL_UNSIGNED_INT, GLYPH_STRIDE_BYTES, baseOffset + 64L);
		gl.glVertexAttribDivisor(ATTR_COLORS, 1);
	}

	// -------------------------------------------------------------------------
	// SDF glyph rasterization & Felzenszwalb 2-pass EDT (O(W * H))
	// -------------------------------------------------------------------------

	private GlyphMetrics getOrMeasureGlyph(final GlyphKey key, final String rawFamily, final String familyKey,
			final int styleFlags, final boolean overlayDefault, final int codePoint) {
		final GlyphMetrics cached = glyphMetricsCache.get(key);
		if (cached != null) return cached;

		final Font font = resolveGlyphFont(rawFamily, familyKey, styleFlags, overlayDefault, codePoint);
		final GlyphVector gv = font.createGlyphVector(GLYPH_FRC, Character.toChars(codePoint));
		final float advanceEm = gv.getGlyphMetrics(0).getAdvanceX() * INV_RASTER_PX;
		final Rectangle2D vb = gv.getVisualBounds();
		final GlyphMetrics measured;
		if (vb.getWidth() <= 0.0 || vb.getHeight() <= 0.0) {
			measured = new GlyphMetrics(false, 0f, 0f, 0f, 0f, advanceEm);
		} else {
			final int minIx = (int) Math.floor(vb.getX());
			final int minIy = (int) Math.floor(vb.getY());
			final int maxIx = (int) Math.ceil(vb.getX() + vb.getWidth());
			final int maxIy = (int) Math.ceil(vb.getY() + vb.getHeight());
			final int tileW = Math.min(ATLAS_SIZE - 2 * TILE_MARGIN, (maxIx - minIx) + 2 * SDF_SPREAD_PX);
			final int tileH = Math.min(ATLAS_SIZE - 2 * TILE_MARGIN, (maxIy - minIy) + 2 * SDF_SPREAD_PX);
			if (tileW <= 0 || tileH <= 0) {
				measured = new GlyphMetrics(false, 0f, 0f, 0f, 0f, advanceEm);
			} else {
				measured = new GlyphMetrics(true, (float) (vb.getX() * INV_RASTER_PX),
						(float) ((vb.getX() + vb.getWidth()) * INV_RASTER_PX),
						(float) (-(vb.getY() + vb.getHeight()) * INV_RASTER_PX), (float) (-vb.getY() * INV_RASTER_PX),
						advanceEm);
			}
		}
		glyphMetricsCache.put(key, measured);
		return measured;
	}

	private void resetAtlas() {
		shelfX = 0;
		shelfY = 0;
		shelfHeight = 0;
		glyphCache.clear();
	}

	private GlyphEntry ensureGlyphTile(final GL4 gl, final GL4StateTracker state, final String rawFamily,
			final String familyKey, final int styleFlags, final boolean overlayDefault, final int codePoint) {
		final Font font = resolveGlyphFont(rawFamily, familyKey, styleFlags, overlayDefault, codePoint);
		final GlyphVector gv = font.createGlyphVector(GLYPH_FRC, Character.toChars(codePoint));
		final float advanceEm = gv.getGlyphMetrics(0).getAdvanceX() * INV_RASTER_PX;
		final Rectangle2D vb = gv.getVisualBounds();

		if (vb.getWidth() <= 0.0 || vb.getHeight() <= 0.0) {
			return new GlyphEntry(false, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, advanceEm);
		}

		final int minIx = (int) Math.floor(vb.getX());
		final int minIy = (int) Math.floor(vb.getY());
		final int maxIx = (int) Math.ceil(vb.getX() + vb.getWidth());
		final int maxIy = (int) Math.ceil(vb.getY() + vb.getHeight());
		final int tileW = Math.min(ATLAS_SIZE - 2 * TILE_MARGIN, (maxIx - minIx) + 2 * SDF_SPREAD_PX);
		final int tileH = Math.min(ATLAS_SIZE - 2 * TILE_MARGIN, (maxIy - minIy) + 2 * SDF_SPREAD_PX);
		if (tileW <= 0 || tileH <= 0) {
			return new GlyphEntry(false, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, advanceEm);
		}

		// Shelf pack with a 1px margin around each tile so linear filtering never bleeds across neighbors.
		final int reqW = tileW + 2 * TILE_MARGIN;
		final int reqH = tileH + 2 * TILE_MARGIN;
		int nextX = shelfX;
		int nextY = shelfY;
		int nextH = shelfHeight;
		if (nextX + reqW > ATLAS_SIZE) {
			nextX = 0;
			nextY += nextH;
			nextH = 0;
		}
		if (nextY + reqH > ATLAS_SIZE) {
			return null;
		}

		final int slotX = nextX + TILE_MARGIN;
		final int slotY = nextY + TILE_MARGIN;
		shelfX = nextX + reqW;
		shelfY = nextY;
		shelfHeight = Math.max(nextH, reqH);

		ensureRasterScratch(tileW, tileH);

		// Render anti-aliased glyph mask onto black background.
		rasterG2d.setColor(Color.BLACK);
		rasterG2d.fillRect(0, 0, tileW, tileH);
		rasterG2d.setColor(Color.WHITE);
		final float drawX = SDF_SPREAD_PX - minIx;
		final float drawY = SDF_SPREAD_PX - minIy;
		rasterG2d.drawGlyphVector(gv, drawX, drawY);

		// Populate squared distance seed grids (TinySDF formulation: 0.5 = exact glyph boundary).
		final int imgStride = rasterImg.getWidth();
		final byte[] src = ((DataBufferByte) rasterImg.getRaster().getDataBuffer()).getData();
		for (int y = 0; y < tileH; y++) {
			final int srcRow = y * imgStride;
			final int dstRow = y * tileW;
			for (int x = 0; x < tileW; x++) {
				final int raw = src[srcRow + x] & 0xFF;
				final int idx = dstRow + x;
				if (raw == 255) {
					edtOuter[idx] = 0f;
					edtInner[idx] = EDT_INF;
				} else if (raw == 0) {
					edtOuter[idx] = EDT_INF;
					edtInner[idx] = 0f;
				} else {
					final float a = raw / 255f;
					final float d = 0.5f - a;
					if (d > 0f) {
						edtOuter[idx] = d * d;
						edtInner[idx] = 0f;
					} else {
						edtOuter[idx] = 0f;
						edtInner[idx] = d * d;
					}
				}
			}
		}

		edt2d(edtOuter, tileW, tileH);
		edt2d(edtInner, tileW, tileH);

		final float invTwoSpread = 1f / (2f * SDF_SPREAD_PX);
		final int pixelCount = tileW * tileH;
		for (int i = 0; i < pixelCount; i++) {
			final float distOut = (float) Math.sqrt(edtOuter[i]);
			final float distIn = (float) Math.sqrt(edtInner[i]);
			final float sd = distIn - distOut;
			final float norm = Math.clamp(0.5f + sd * invTwoSpread, 0f, 1f);
			tileOutBytes[i] = (byte) Math.round(norm * 255f);
		}

		// Upload the SDF tile surrounded by a zeroed 1px gutter so uninitialized atlas texels never bleed under
		// linear filtering on drivers that do not zero-initialize glTexImage2D(null).
		final int upW = reqW;
		final int upH = reqH;
		final int upPixels = upW * upH;
		if (tileUploadBuf.capacity() < upPixels) {
			tileUploadBuf = ByteBuffer.allocateDirect(Math.max(upPixels, 160 * 160)).order(ByteOrder.nativeOrder());
		}
		tileUploadBuf.clear();
		for (int i = 0; i < upW; i++) {
			tileUploadBuf.put((byte) 0);
		}
		for (int y = 0; y < tileH; y++) {
			tileUploadBuf.put((byte) 0);
			tileUploadBuf.put(tileOutBytes, y * tileW, tileW);
			tileUploadBuf.put((byte) 0);
		}
		for (int i = 0; i < upW; i++) {
			tileUploadBuf.put((byte) 0);
		}
		tileUploadBuf.flip();

		state.bindTexture(TEX_UNIT_ATLAS, GL.GL_TEXTURE_2D, atlasTex);
		gl.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1);
		gl.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, slotX - TILE_MARGIN, slotY - TILE_MARGIN, upW, upH, GL2ES2.GL_RED,
				GL.GL_UNSIGNED_BYTE, tileUploadBuf);
		gl.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 4);

		final float u0 = slotX * INV_ATLAS_SIZE;
		final float v0 = slotY * INV_ATLAS_SIZE;
		final float uW = tileW * INV_ATLAS_SIZE;
		final float vH = tileH * INV_ATLAS_SIZE;

		final float leftEm = (minIx - SDF_SPREAD_PX) * INV_RASTER_PX;
		final float topEm = -(minIy - SDF_SPREAD_PX) * INV_RASTER_PX;
		final float widthEm = tileW * INV_RASTER_PX;
		final float heightEm = tileH * INV_RASTER_PX;
		final float bottomEm = topEm - heightEm;

		final float inkMinXEm = (float) (vb.getX() * INV_RASTER_PX);
		final float inkMaxXEm = (float) ((vb.getX() + vb.getWidth()) * INV_RASTER_PX);
		final float inkMinYEm = (float) (-(vb.getY() + vb.getHeight()) * INV_RASTER_PX);
		final float inkMaxYEm = (float) (-vb.getY() * INV_RASTER_PX);

		return new GlyphEntry(true, u0, v0, uW, vH, leftEm, bottomEm, widthEm, heightEm, inkMinXEm, inkMaxXEm,
				inkMinYEm, inkMaxYEm, advanceEm);
	}

	private void edt2d(final float[] grid, final int w, final int h) {
		// Pass 1: columns.
		for (int x = 0; x < w; x++) {
			for (int y = 0; y < h; y++) {
				edtRowF[y] = grid[y * w + x];
			}
			edt1d(edtRowF, edtRowD, edtV, edtZ, h);
			for (int y = 0; y < h; y++) {
				grid[y * w + x] = edtRowD[y];
			}
		}
		// Pass 2: rows.
		for (int y = 0; y < h; y++) {
			final int row = y * w;
			System.arraycopy(grid, row, edtRowF, 0, w);
			edt1d(edtRowF, edtRowD, edtV, edtZ, w);
			System.arraycopy(edtRowD, 0, grid, row, w);
		}
	}

	private static void edt1d(final float[] f, final float[] d, final int[] v, final float[] z, final int n) {
		int k = -1;
		for (int q = 0; q < n; q++) {
			final float fq = f[q];
			if (fq >= EDT_INF_THRESHOLD) continue;
			if (k < 0) {
				k = 0;
				v[0] = q;
				z[0] = Float.NEGATIVE_INFINITY;
				z[1] = Float.POSITIVE_INFINITY;
				continue;
			}
			while (k >= 0) {
				final int r = v[k];
				final float s = ((fq + q * q) - (f[r] + r * r)) / (2f * (q - r));
				if (k == 0 || s > z[k]) {
					k++;
					v[k] = q;
					z[k] = s;
					z[k + 1] = Float.POSITIVE_INFINITY;
					break;
				}
				k--;
			}
		}
		if (k < 0) {
			Arrays.fill(d, 0, n, EDT_INF);
			return;
		}
		int idx = 0;
		for (int q = 0; q < n; q++) {
			while (z[idx + 1] < q) {
				idx++;
			}
			final int r = v[idx];
			final float dx = q - r;
			d[q] = dx * dx + f[r];
		}
	}

	private void ensureRasterScratch(final int w, final int h) {
		if (rasterImg == null || rasterImg.getWidth() < w || rasterImg.getHeight() < h) {
			if (rasterG2d != null) {
				rasterG2d.dispose();
			}
			final int newW = Math.max(w, rasterImg != null ? rasterImg.getWidth() : 128);
			final int newH = Math.max(h, rasterImg != null ? rasterImg.getHeight() : 128);
			rasterImg = new BufferedImage(newW, newH, BufferedImage.TYPE_BYTE_GRAY);
			rasterG2d = rasterImg.createGraphics();
			rasterG2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			rasterG2d.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
					RenderingHints.VALUE_FRACTIONALMETRICS_ON);
			rasterG2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		}
		final int pixels = w * h;
		if (edtOuter == null || edtOuter.length < pixels) {
			final int cap = Math.max(pixels, 128 * 128);
			edtOuter = new float[cap];
			edtInner = new float[cap];
			tileOutBytes = new byte[cap];
			tileUploadBuf = ByteBuffer.allocateDirect(cap).order(ByteOrder.nativeOrder());
		}
		final int maxDim = Math.max(w, h);
		if (edtRowF == null || edtRowF.length < maxDim) {
			final int cap = Math.max(maxDim, 256);
			edtRowF = new float[cap];
			edtRowD = new float[cap];
			edtV = new int[cap];
			edtZ = new float[cap + 1];
		}
	}

	// -------------------------------------------------------------------------
	// Lazy 3D extruded & wireframe outline path (0 bytes until first used)
	// -------------------------------------------------------------------------

	private void renderExtrudedBatch(final GL4RenderGraph.RenderContext ctx, final LayerDescriptor desc,
			final float zOffset, final boolean mapOrder, final boolean transparentPass) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final GPUMemoryArena arena = ctx.arena();
		if (arena == null) return;

		if (sceneMergedProgram == null) {
			sceneMergedProgram = ctx.shaders().getOrLoad(gl, "scene_merged", "scene.vert", "scene.frag");
			state.bindProgram(sceneMergedProgram.id());
			sceneMergedProgram.setInt(gl, "uTexture", 0);
			sceneMergedProgram.setInt(gl, "uAtlasTexture", 1);
			sceneMergedProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
			state.bindProgram(0);
		}
		if (dummyShadowTex == 0) {
			dummyShadowTex = createDummyShadowTexture(gl, state);
		}

		final int shadowTex = ctx.framebuffers().getShadowTex();
		state.bindTexture(0, GL.GL_TEXTURE_2D, dummyWhiteTex);
		state.bindTexture(1, GL2ES3.GL_TEXTURE_2D_ARRAY, ctx.textures().getAtlasTextureArrayId());
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, shadowTex != 0 ? shadowTex : dummyShadowTex);
		state.setDepth(!mapOrder, !transparentPass, GL.GL_LEQUAL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.bindProgram(sceneMergedProgram.id());

		final float ppmu = computePixelsPerModelUnit(ctx, ctx.frame());
		final boolean lightingOn = ctx.frame().lightingEnabled();
		final int bgRgba = ctx.frame().bgRgba();
		final float bgLum = 0.2126f * ((bgRgba & 0xFF) / 255f) + 0.7152f * (((bgRgba >>> 8) & 0xFF) / 255f)
				+ 0.0722f * (((bgRgba >>> 16) & 0xFF) / 255f);
		final int adaptiveRgba = bgLum > 0.35f ? 0xFF000000 : 0xFFFFFFFF;
		sceneMergedProgram.setInt(gl, "uUseAtlas", 0);
		sceneMergedProgram.setInt(gl, "uForceTextured", 0);
		sceneMergedProgram.setInt(gl, "uPremultiplyTex", 0);

		for (int i = 0; i < deferredExtruded.size(); i++) {
			final LayerPacket.TextCommand cmd = deferredExtruded.get(i);
			final float effectiveAlpha = deferredExtrudeAlphas.get(i);
			final ExtrudeEntry entry = getOrCreateExtrudeEntry(arena, cmd);
			if (entry == null || entry.slice == null || entry.slice.indexCount() <= 0) continue;

			final float scale = cmd.perspective() ? 1f / ppmu : 1f;
			final float shiftX = -entry.minX - (entry.maxX - entry.minX) * cmd.anchorX();
			final float shiftY = -entry.minY - (entry.maxY - entry.minY) * cmd.anchorY();

			extrudeModel.set(layerModel).translate(cmd.x(), cmd.y(), cmd.z());
			if (cmd.rotAngleDeg() != 0f) {
				rotateSafe(extrudeModel, cmd.rotAngleDeg(), cmd.rotAxisX(), cmd.rotAxisY(), cmd.rotAxisZ());
			}
			// Match legacy TextDrawer: text depth is expressed in font/pixel units alongside font size, so scale all
			// three axes uniformly by 1 / ppmu instead of leaving Z unscaled in raw world units.
			extrudeModel.scale(scale, scale, scale).translate(shiftX, shiftY, 0f);
			extrudeModel.normal(extrudeNormalMat);
			if (!Float.isFinite(extrudeNormalMat.m00) || !Float.isFinite(extrudeNormalMat.m11)
					|| !Float.isFinite(extrudeNormalMat.m22)) {
				extrudeNormalMat.identity();
			}

			final int rawRgba = cmd.adaptiveColor() ? adaptiveRgba
					: (cmd.wireframe() && ((cmd.borderRgba() >>> 24) & 0xFF) > 0 ? cmd.borderRgba() : cmd.rgba());
			final float tr = (rawRgba & 0xFF) / 255f;
			final float tg = ((rawRgba >>> 8) & 0xFF) / 255f;
			final float tb = ((rawRgba >>> 16) & 0xFF) / 255f;
			final float ta = ((rawRgba >>> 24) & 0xFF) / 255f;

			ctx.uniformBuffers().uploadLayer(gl, extrudeModel, extrudeNormalMat, effectiveAlpha, zOffset,
					desc.layerId(), 0, tr, tg, tb, ta);
			sceneMergedProgram.setInt(gl, "uBatchFlags",
					(!entry.wireframe && lightingOn) ? VertexLayouts.FLAG_LIT : 0);

			state.bindVao(entry.slice.vao());
			final int primitive = entry.wireframe ? GL.GL_LINES : GL.GL_TRIANGLES;
			gl.glDrawElementsBaseVertex(primitive, entry.slice.indexCount(), GL.GL_UNSIGNED_INT,
					(long) entry.slice.firstIndex() * Integer.BYTES, entry.slice.baseVertex());
			ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.TEXT, 1);

			if (!cmd.wireframe() && ((cmd.borderRgba() >>> 24) & 0xFF) > 0) {
				final ExtrudeEntry borderEntry = getOrCreateExtrudeEntry(arena, cmd, true, false);
				if (borderEntry != null && borderEntry.slice != null && borderEntry.slice.indexCount() > 0) {
					final int bRgba = cmd.borderRgba();
					ctx.uniformBuffers().uploadLayer(gl, extrudeModel, extrudeNormalMat, effectiveAlpha,
							zOffset + 1e-4f, desc.layerId(), 0, (bRgba & 0xFF) / 255f, ((bRgba >>> 8) & 0xFF) / 255f,
							((bRgba >>> 16) & 0xFF) / 255f, ((bRgba >>> 24) & 0xFF) / 255f);
					sceneMergedProgram.setInt(gl, "uBatchFlags", 0);
					state.bindVao(borderEntry.slice.vao());
					gl.glDrawElementsBaseVertex(GL.GL_LINES, borderEntry.slice.indexCount(), GL.GL_UNSIGNED_INT,
							(long) borderEntry.slice.firstIndex() * Integer.BYTES, borderEntry.slice.baseVertex());
					ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.TEXT, 1);
				}
			}
		}
	}

	private ExtrudeEntry getOrCreateExtrudeEntry(final GPUMemoryArena arena, final LayerPacket.TextCommand cmd) {
		return getOrCreateExtrudeEntry(arena, cmd, cmd.wireframe(), cmd.wireframe());
	}

	private ExtrudeEntry getOrCreateExtrudeEntry(final GPUMemoryArena arena, final LayerPacket.TextCommand cmd,
			final boolean wireframe, final boolean includeDepthStruts) {
		if (extrudeCache == null) {
			extrudeCache = new LinkedHashMap<>(16, 0.75f, true);
		}
		final LayerPacket.FontSpec spec = cmd.font();
		final String rawFamily = spec != null && spec.family() != null ? spec.family() : "Default";
		final int styleFlags = spec != null ? spec.styleFlags() : 0;
		final float sizePt = spec != null ? Math.max(1f, spec.sizePt()) : 12f;
		final String familyKey = normalizeFamilyKey(rawFamily, false);
		final float depth = Math.max(0f, cmd.depth());
		final ExtrudeKey key = new ExtrudeKey(familyKey, styleFlags, sizePt, cmd.text(),
				wireframe && !includeDepthStruts ? -depth : depth, wireframe);

		final ExtrudeEntry existing = extrudeCache.get(key);
		if (existing != null) return existing;

		final ExtrudeEntry created = buildExtrudeEntry(arena, rawFamily, familyKey, styleFlags, sizePt, cmd.text(),
				depth, wireframe, includeDepthStruts);
		if (created == null) return null;

		while ((extrudeCache.size() >= MAX_EXTRUDE_CACHE_ENTRIES
				|| extrudeCacheBytes + created.bytes > MAX_EXTRUDE_CACHE_BYTES) && !extrudeCache.isEmpty()) {
			final var it = extrudeCache.entrySet().iterator();
			final ExtrudeEntry evicted = it.next().getValue();
			it.remove();
			extrudeCacheBytes -= evicted.bytes;
			if (evicted.slice != null) {
				arena.free(evicted.slice);
			}
		}
		extrudeCache.put(key, created);
		extrudeCacheBytes += created.bytes;
		return created;
	}

	private ExtrudeEntry buildExtrudeEntry(final GPUMemoryArena arena, final String rawFamily, final String familyKey,
			final int styleFlags, final float sizePt, final String text, final float depth, final boolean wireframe,
			final boolean includeDepthStruts) {
		final Font font = resolveFont(rawFamily, familyKey, styleFlags, false).deriveFont(sizePt);
		final Shape shape = font.createGlyphVector(GLYPH_FRC, text).getOutline();
		final List<double[]> contours = extractContours(shape.getPathIterator(Y_FLIP, OUTLINE_FLATNESS));
		if (contours.isEmpty()) return null;

		float minX = Float.POSITIVE_INFINITY;
		float maxX = Float.NEGATIVE_INFINITY;
		float minY = Float.POSITIVE_INFINITY;
		float maxY = Float.NEGATIVE_INFINITY;
		for (final double[] ring : contours) {
			for (int i = 0; i < ring.length; i += 2) {
				final float x = (float) ring[i];
				final float y = (float) ring[i + 1];
				if (x < minX) minX = x;
				if (x > maxX) maxX = x;
				if (y < minY) minY = y;
				if (y > maxY) maxY = y;
			}
		}

		final int whiteRgba = VertexLayouts.packRgba8(255, 255, 255, 255);
		final List<Float> verts = new ArrayList<>();
		final List<Float> norms = new ArrayList<>();
		final List<Integer> inds = new ArrayList<>();

		if (wireframe) {
			for (final double[] ring : contours) {
				final int n = ring.length / 2;
				if (n < 2) continue;
				final int frontBase = verts.size() / 3;
				for (int i = 0; i < n; i++) {
					addVertex(verts, norms, (float) ring[i * 2], (float) ring[i * 2 + 1], depth, 0f, 0f, 1f);
					inds.add(frontBase + i);
					inds.add(frontBase + (i + 1) % n);
				}
				if (includeDepthStruts && depth > 0f) {
					final int backBase = verts.size() / 3;
					for (int i = 0; i < n; i++) {
						addVertex(verts, norms, (float) ring[i * 2], (float) ring[i * 2 + 1], 0f, 0f, 0f, -1f);
						inds.add(backBase + i);
						inds.add(backBase + (i + 1) % n);
						inds.add(backBase + i);
						inds.add(frontBase + i);
					}
				}
			}
		} else {
			final int nContours = contours.size();
			final boolean[] isHole = new boolean[nContours];
			final List<List<double[]>> holeLists = new ArrayList<>(nContours);
			for (int i = 0; i < nContours; i++) {
				holeLists.add(null);
			}
			// Determine outer vs hole nesting via ray-cast parity against all other contours.
			final int[] parentOuter = new int[nContours];
			Arrays.fill(parentOuter, -1);
			for (int i = 0; i < nContours; i++) {
				final double px = contours.get(i)[0];
				final double py = contours.get(i)[1];
				int nesting = 0;
				int closestParent = -1;
				double closestArea = Double.POSITIVE_INFINITY;
				for (int j = 0; j < nContours; j++) {
					if (i == j) continue;
					final double areaJ = Math.abs(contourSignedArea2(contours.get(j)));
					if (areaJ > Math.abs(contourSignedArea2(contours.get(i))) && pointInRing(px, py, contours.get(j))) {
						nesting++;
						if (areaJ < closestArea) {
							closestArea = areaJ;
							closestParent = j;
						}
					}
				}
				if ((nesting & 1) == 1) {
					isHole[i] = true;
					parentOuter[i] = closestParent;
				}
			}
			for (int i = 0; i < nContours; i++) {
				if (isHole[i] && parentOuter[i] >= 0) {
					List<double[]> hl = holeLists.get(parentOuter[i]);
					if (hl == null) {
						hl = new ArrayList<>();
						holeLists.set(parentOuter[i], hl);
					}
					hl.add(contours.get(i));
				}
			}

			for (int i = 0; i < nContours; i++) {
				if (isHole[i]) continue;
				final double[] outer = contours.get(i);
				final List<double[]> holes = holeLists.get(i);
				final List<double[]> combined = new ArrayList<>();
				combined.add(outer);
				if (holes != null) combined.addAll(holes);

				final int[] capTris = triangulateContourWithHoles(outer, holes);
				final int totalPts = countContourPoints(combined);
				if (capTris.length == 0 || totalPts < 3) continue;

				// Front cap at z = depth (+Z normal).
				final int frontBase = verts.size() / 3;
				appendRingVertices(combined, depth, 0f, 0f, 1f, verts, norms);
				for (int t = 0; t < capTris.length; t += 3) {
					inds.add(frontBase + capTris[t]);
					inds.add(frontBase + capTris[t + 1]);
					inds.add(frontBase + capTris[t + 2]);
				}

				if (depth > 0f) {
					// Back cap at z = 0 (-Z normal, reversed winding).
					final int backBase = verts.size() / 3;
					appendRingVertices(combined, 0f, 0f, 0f, -1f, verts, norms);
					for (int t = 0; t < capTris.length; t += 3) {
						inds.add(backBase + capTris[t]);
						inds.add(backBase + capTris[t + 2]);
						inds.add(backBase + capTris[t + 1]);
					}
				}
			}

			if (depth > 0f) {
				// Side wall quads connecting z = 0 and z = depth with flat outward normals.
				for (int i = 0; i < nContours; i++) {
					final double[] ring = contours.get(i);
					final int n = ring.length / 2;
					if (n < 2) continue;
					final boolean wantCcw = !isHole[i];
					final boolean isCcw = contourSignedArea2(ring) > 0d;
					final boolean flip = wantCcw != isCcw;

					for (int e = 0; e < n; e++) {
						final int a = flip ? (e + 1) % n : e;
						final int b = flip ? e : (e + 1) % n;
						final float x0 = (float) ring[a * 2];
						final float y0 = (float) ring[a * 2 + 1];
						final float x1 = (float) ring[b * 2];
						final float y1 = (float) ring[b * 2 + 1];
						final float dx = x1 - x0;
						final float dy = y1 - y0;
						final float len = (float) Math.hypot(dx, dy);
						if (len <= 1e-6f) continue;
						final float nx = dy / len;
						final float ny = -dx / len;

						final int base = verts.size() / 3;
						addVertex(verts, norms, x0, y0, 0f, nx, ny, 0f);
						addVertex(verts, norms, x1, y1, 0f, nx, ny, 0f);
						addVertex(verts, norms, x1, y1, depth, nx, ny, 0f);
						addVertex(verts, norms, x0, y0, depth, nx, ny, 0f);

						inds.add(base);
						inds.add(base + 1);
						inds.add(base + 2);
						inds.add(base);
						inds.add(base + 2);
						inds.add(base + 3);
					}
				}
			}
		}

		final int vertexCount = verts.size() / 3;
		final int indexCount = inds.size();
		if (vertexCount == 0 || indexCount == 0) return null;

		final ByteBuffer vBuf = ByteBuffer.allocateDirect(vertexCount * VertexLayouts.MESH_STRIDE)
				.order(ByteOrder.nativeOrder());
		for (int v = 0; v < vertexCount; v++) {
			final int p = v * 3;
			VertexLayouts.writeMeshVertex(vBuf, verts.get(p), verts.get(p + 1), verts.get(p + 2), norms.get(p),
					norms.get(p + 1), norms.get(p + 2), whiteRgba, 0f, 0f);
		}
		vBuf.flip();

		final IntBuffer iBuf = ByteBuffer.allocateDirect(indexCount * Integer.BYTES).order(ByteOrder.nativeOrder())
				.asIntBuffer();
		for (int k = 0; k < indexCount; k++) {
			iBuf.put(inds.get(k));
		}
		iBuf.flip();

		final GPUMemoryArena.ArenaSlice slice = arena.allocate(vBuf, iBuf, null);
		return new ExtrudeEntry(slice, minX, maxX, minY, maxY, wireframe);
	}

	private static void addVertex(final List<Float> verts, final List<Float> norms, final float x, final float y,
			final float z, final float nx, final float ny, final float nz) {
		verts.add(x);
		verts.add(y);
		verts.add(z);
		norms.add(nx);
		norms.add(ny);
		norms.add(nz);
	}

	private static void appendRingVertices(final List<double[]> rings, final float z, final float nx, final float ny,
			final float nz, final List<Float> verts, final List<Float> norms) {
		for (final double[] ring : rings) {
			final int n = ring.length / 2;
			for (int i = 0; i < n; i++) {
				addVertex(verts, norms, (float) ring[i * 2], (float) ring[i * 2 + 1], z, nx, ny, nz);
			}
		}
	}

	private static int countContourPoints(final List<double[]> rings) {
		int total = 0;
		for (final double[] r : rings) {
			total += r.length / 2;
		}
		return total;
	}

	private static List<double[]> extractContours(final PathIterator pi) {
		final List<double[]> contours = new ArrayList<>();
		final List<Double> curr = new ArrayList<>();
		final double[] coords = new double[6];
		while (!pi.isDone()) {
			final int type = pi.currentSegment(coords);
			if (type == PathIterator.SEG_MOVETO) {
				flushContour(curr, contours);
				curr.add(coords[0]);
				curr.add(coords[1]);
			} else if (type == PathIterator.SEG_LINETO) {
				final int sz = curr.size();
				if (sz < 2 || Math.abs(coords[0] - curr.get(sz - 2)) > CONTOUR_EPS
						|| Math.abs(coords[1] - curr.get(sz - 1)) > CONTOUR_EPS) {
					curr.add(coords[0]);
					curr.add(coords[1]);
				}
			} else if (type == PathIterator.SEG_CLOSE) {
				flushContour(curr, contours);
			}
			pi.next();
		}
		flushContour(curr, contours);
		return contours;
	}

	private static void flushContour(final List<Double> curr, final List<double[]> contours) {
		int sz = curr.size();
		while (sz >= 4 && Math.abs(curr.get(sz - 2) - curr.get(0)) <= CONTOUR_EPS
				&& Math.abs(curr.get(sz - 1) - curr.get(1)) <= CONTOUR_EPS) {
			sz -= 2;
		}
		if (sz >= 6) {
			final double[] arr = new double[sz];
			for (int i = 0; i < sz; i++) {
				arr[i] = curr.get(i);
			}
			contours.add(arr);
		}
		curr.clear();
	}

	private static double contourSignedArea2(final double[] ring) {
		final int n = ring.length / 2;
		double sum = 0d;
		for (int i = 0, j = n - 1; i < n; j = i++) {
			sum += (ring[j * 2] - ring[i * 2]) * (ring[i * 2 + 1] + ring[j * 2 + 1]);
		}
		return sum;
	}

	private static boolean pointInRing(final double px, final double py, final double[] ring) {
		final int n = ring.length / 2;
		boolean inside = false;
		for (int i = 0, j = n - 1; i < n; j = i++) {
			final double xi = ring[i * 2], yi = ring[i * 2 + 1];
			final double xj = ring[j * 2], yj = ring[j * 2 + 1];
			if (((yi > py) != (yj > py)) && (px < (xj - xi) * (py - yi) / (yj - yi) + xi)) {
				inside = !inside;
			}
		}
		return inside;
	}

	/** Compact pure-Java ear-clipping triangulator for glyph contours with holes (CCW outer, CW holes). */
	private static final class RingNode {
		final int idx;
		final double x;
		final double y;
		RingNode prev;
		RingNode next;

		RingNode(final int idx, final double x, final double y) {
			this.idx = idx;
			this.x = x;
			this.y = y;
		}
	}

	private static int[] triangulateContourWithHoles(final double[] outer, final List<double[]> holes) {
		RingNode outerList = buildRingList(outer, 0, true);
		if (outerList == null) return new int[0];

		if (holes != null && !holes.isEmpty()) {
			int offset = outer.length / 2;
			final List<RingNode> holeStarts = new ArrayList<>(holes.size());
			for (final double[] h : holes) {
				final RingNode hl = buildRingList(h, offset, false);
				offset += h.length / 2;
				if (hl != null) {
					holeStarts.add(leftmostNode(hl));
				}
			}
			holeStarts.sort((a, b) -> Double.compare(a.x, b.x));
			for (final RingNode hole : holeStarts) {
				final RingNode bridge = findBridgeNode(hole, outerList);
				if (bridge != null) {
					final RingNode bCopy = new RingNode(bridge.idx, bridge.x, bridge.y);
					final RingNode hCopy = new RingNode(hole.idx, hole.x, hole.y);
					final RingNode bNext = bridge.next;
					final RingNode hPrev = hole.prev;
					bridge.next = hole;
					hole.prev = bridge;
					hPrev.next = hCopy;
					hCopy.prev = hPrev;
					hCopy.next = bCopy;
					bCopy.prev = hCopy;
					bCopy.next = bNext;
					bNext.prev = bCopy;
				}
			}
		}

		final List<Integer> tris = new ArrayList<>();
		RingNode cur = outerList;
		RingNode stop = cur;
		int guard = 0;
		int count = 0;
		RingNode t = cur;
		do {
			count++;
			t = t.next;
		} while (t != cur);
		guard = count * 4 + 16;

		while (cur.prev != cur.next && guard-- > 0) {
			if (isEarNode(cur)) {
				tris.add(cur.prev.idx);
				tris.add(cur.idx);
				tris.add(cur.next.idx);
				cur.prev.next = cur.next;
				cur.next.prev = cur.prev;
				cur = cur.next.next;
				stop = cur;
				continue;
			}
			cur = cur.next;
			if (cur == stop) break;
		}
		final int[] out = new int[tris.size()];
		for (int i = 0; i < out.length; i++) {
			out[i] = tris.get(i);
		}
		return out;
	}

	private static RingNode buildRingList(final double[] ring, final int baseIdx, final boolean wantCcw) {
		final int n = ring.length / 2;
		if (n < 3) return null;
		final boolean isCcw = contourSignedArea2(ring) > 0d;
		RingNode first = null;
		RingNode last = null;
		if (wantCcw == isCcw) {
			for (int i = 0; i < n; i++) {
				final RingNode node = new RingNode(baseIdx + i, ring[i * 2], ring[i * 2 + 1]);
				if (first == null) first = node;
				else {
					last.next = node;
					node.prev = last;
				}
				last = node;
			}
		} else {
			for (int i = n - 1; i >= 0; i--) {
				final RingNode node = new RingNode(baseIdx + i, ring[i * 2], ring[i * 2 + 1]);
				if (first == null) first = node;
				else {
					last.next = node;
					node.prev = last;
				}
				last = node;
			}
		}
		last.next = first;
		first.prev = last;
		return first;
	}

	private static RingNode leftmostNode(final RingNode start) {
		RingNode best = start;
		RingNode p = start.next;
		while (p != start) {
			if (p.x < best.x || (p.x == best.x && p.y < best.y)) {
				best = p;
			}
			p = p.next;
		}
		return best;
	}

	private static RingNode findBridgeNode(final RingNode hole, final RingNode outer) {
		final double hx = hole.x;
		final double hy = hole.y;
		double qx = Double.NEGATIVE_INFINITY;
		RingNode m = null;
		RingNode p = outer;
		do {
			if (hy <= p.y && hy >= p.next.y && p.next.y != p.y) {
				final double x = p.x + (hy - p.y) * (p.next.x - p.x) / (p.next.y - p.y);
				if (x <= hx && x > qx) {
					qx = x;
					m = p.x < p.next.x ? p : p.next;
					if (x == hx) return m;
				}
			}
			p = p.next;
		} while (p != outer);
		if (m == null) return null;

		final RingNode stop = m;
		final double mx = m.x;
		final double my = m.y;
		double tanMin = Double.POSITIVE_INFINITY;
		p = m;
		do {
			if (hx >= p.x && p.x >= mx && hx != p.x
					&& triContains(hy < my ? hx : qx, hy, mx, my, hy < my ? qx : hx, hy, p.x, p.y)) {
				final double tan = Math.abs(hy - p.y) / (hx - p.x);
				if (tan < tanMin || (tan == tanMin && p.x > m.x)) {
					m = p;
					tanMin = tan;
				}
			}
			p = p.next;
		} while (p != stop);
		return m;
	}

	private static boolean isEarNode(final RingNode ear) {
		final RingNode a = ear.prev;
		final RingNode b = ear;
		final RingNode c = ear.next;
		if (cross2(a.x, a.y, b.x, b.y, c.x, c.y) <= 0d) return false;
		RingNode p = c.next;
		while (p != a) {
			if (triContains(a.x, a.y, b.x, b.y, c.x, c.y, p.x, p.y)
					&& cross2(p.prev.x, p.prev.y, p.x, p.y, p.next.x, p.next.y) <= 0d) {
				return false;
			}
			p = p.next;
		}
		return true;
	}

	private static double cross2(final double ax, final double ay, final double bx, final double by, final double cx,
			final double cy) {
		return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
	}

	private static boolean triContains(final double ax, final double ay, final double bx, final double by,
			final double cx, final double cy, final double px, final double py) {
		return cross2(ax, ay, bx, by, px, py) >= 0d && cross2(bx, by, cx, cy, px, py) >= 0d
				&& cross2(cx, cy, ax, ay, px, py) >= 0d;
	}

	// -------------------------------------------------------------------------
	// Font loading (bundled Poppins / JetBrainsMonoNL + system AWT fallback)
	// -------------------------------------------------------------------------

	private static String normalizeFamilyKey(final String rawFamily, final boolean overlayDefault) {
		final String lower = rawFamily.trim().toLowerCase(Locale.ROOT);
		if (lower.isEmpty() || "default".equals(lower)) {
			return overlayDefault ? "jetbrainsmononl" : "poppins";
		}
		if (lower.startsWith("jetbrainsmononl")) return "jetbrainsmononl";
		if (lower.startsWith("poppins")) return "poppins";
		return lower;
	}

	private Font resolveGlyphFont(final String rawFamily, final String familyKey, final int styleFlags,
			final boolean overlayDefault, final int codePoint) {
		final Font primary = resolveFont(rawFamily, familyKey, styleFlags, overlayDefault).deriveFont(RASTER_PX);
		if (primary.canDisplay(codePoint)) return primary;

		final Font bundled = loadBundledFont(overlayDefault, styleFlags).deriveFont(RASTER_PX);
		if (bundled.canDisplay(codePoint)) return bundled;

		final Font logical = resolveLogicalFont(overlayDefault, styleFlags).deriveFont(RASTER_PX);
		if (logical.canDisplay(codePoint)) return logical;

		if (overlayDefault) {
			final Font sansFallback = resolveLogicalFont(false, styleFlags).deriveFont(RASTER_PX);
			if (sansFallback.canDisplay(codePoint)) return sansFallback;
		}
		return primary;
	}

	private Font resolveLogicalFont(final boolean monospace, final int styleFlags) {
		final int slot = (monospace ? 4 : 0) | (styleFlags & 3);
		Font cached = logicalFonts[slot];
		if (cached != null) return cached;
		final int awtStyle = ((styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0 ? Font.BOLD : 0)
				| ((styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0 ? Font.ITALIC : 0);
		cached = new Font(monospace ? Font.MONOSPACED : Font.SANS_SERIF, awtStyle, 1);
		logicalFonts[slot] = cached;
		return cached;
	}

	private Font resolveFont(final String rawFamily, final String familyKey, final int styleFlags,
			final boolean overlayDefault) {
		if ("poppins".equals(familyKey)) return loadBundledFont(false, styleFlags);
		if ("jetbrainsmononl".equals(familyKey)) return loadBundledFont(true, styleFlags);

		final String cacheKey = familyKey + "#" + styleFlags;
		final Font cached = fontCache.get(cacheKey);
		if (cached != null) return cached;

		final int awtStyle = ((styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0 ? Font.BOLD : 0)
				| ((styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0 ? Font.ITALIC : 0);
		Font candidate = new Font(rawFamily.trim(), awtStyle, 1);
		if ("Dialog".equalsIgnoreCase(candidate.getFamily()) && !"dialog".equals(familyKey)) {
			// Uninstalled font name: fall back to monospace only when the requested family is monospaced, otherwise
			// use proportional sans-serif (Poppins) rather than forcing wide monospace on overlay text.
			final boolean wantsMono = overlayDefault || familyKey.contains("mono") || familyKey.contains("courier")
					|| familyKey.contains("consolas") || familyKey.contains("code");
			candidate = loadBundledFont(wantsMono, styleFlags);
		}
		fontCache.put(cacheKey, candidate);
		return candidate;
	}

	private Font loadBundledFont(final boolean monospace, final int styleFlags) {
		final int idx = (styleFlags & 3);
		final Font[] slots = monospace ? jetbrainsFonts : poppinsFonts;
		final boolean[] tried = monospace ? jetbrainsLoaded : poppinsLoaded;
		if (tried[idx] && slots[idx] != null) return slots[idx];
		tried[idx] = true;

		final boolean bold = (styleFlags & LayerPacket.FontSpec.STYLE_BOLD) != 0;
		final boolean italic = (styleFlags & LayerPacket.FontSpec.STYLE_ITALIC) != 0;
		final String base = monospace ? "JetBrainsMonoNL" : "Poppins";
		final String variant = bold && italic ? "BoldItalic" : bold ? "Bold" : italic ? "Italic" : "Regular";
		final String resourcePath = "/fonts/" + base + "-" + variant + ".ttf";
		try (InputStream is = TextPass.class.getResourceAsStream(resourcePath)) {
			if (is != null) {
				final Font loaded = Font.createFont(Font.TRUETYPE_FONT, is);
				slots[idx] = loaded;
				return loaded;
			}
		} catch (final Exception _) {
			// Fall through to standard JDK headless logical font below.
		}
		final int awtStyle = (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0);
		final Font fallback = new Font(monospace ? Font.MONOSPACED : Font.SANS_SERIF, awtStyle, 1);
		slots[idx] = fallback;
		return fallback;
	}

	// -------------------------------------------------------------------------
	// GL texture & adaptive background snapshot helpers
	// -------------------------------------------------------------------------

	private int acquireSceneSnapshot(final GL4 gl, final GL4StateTracker state, final FramebufferPool fbos,
			final int mainW, final int mainH, final boolean screenOverlayPass) {
		if (!screenOverlayPass && !currentResolvedTarget && fbos.getMainSamples() > 0) {
			// Resolve MSAA mainFbo into the separate resolvedColorTex so sampling causes zero feedback loops.
			fbos.resolveMainToTextures(gl, state);
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getMainFbo());
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
			gl.glReadBuffer(GL.GL_COLOR_ATTACHMENT0);
			return fbos.getResolvedColorTex();
		}

		// Capture from the active post-composite target (screen FBO 0, keystoneFbo, or snapshotFbo) for screen
		// overlays so adaptive text sees both the composited scene and overlay panel backgrounds, and restore that
		// exact draw FBO afterwards so JOGL swapBuffers never sees an offscreen FBO left bound on macOS.
		final int prevDrawFbo = screenOverlayPass ? state.getBoundDrawFramebuffer() : fbos.getResolvedFbo();
		final int snapW = screenOverlayPass && state.getViewportWidth() > 0 ? state.getViewportWidth() : mainW;
		final int snapH = screenOverlayPass && state.getViewportHeight() > 0 ? state.getViewportHeight() : mainH;

		if (adaptiveSnapshotTex == 0 || adaptiveSnapW != snapW || adaptiveSnapH != snapH) {
			deleteTexture(gl, adaptiveSnapshotTex);
			adaptiveSnapW = snapW;
			adaptiveSnapH = snapH;
			gl.glGenTextures(1, singleId, 0);
			adaptiveSnapshotTex = singleId[0];
			state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, adaptiveSnapshotTex);
			gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, snapW, snapH, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, null);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
			gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		}
		state.bindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, prevDrawFbo);
		gl.glReadBuffer(prevDrawFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, adaptiveSnapshotTex);
		gl.glCopyTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, 0, 0, snapW, snapH);

		if (!screenOverlayPass && !currentResolvedTarget) {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, fbos.getMainFbo());
			gl.glDrawBuffers(MAIN_DRAW_BUFFERS.length, MAIN_DRAW_BUFFERS, 0);
		} else {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, prevDrawFbo);
			gl.glDrawBuffer(prevDrawFbo == 0 ? GL.GL_BACK : GL.GL_COLOR_ATTACHMENT0);
		}
		return adaptiveSnapshotTex;
	}

	private int createR8AtlasTexture(final GL4 gl, final GL4StateTracker state) {
		gl.glGenTextures(1, singleId, 0);
		final int id = singleId[0];
		state.bindTexture(TEX_UNIT_ATLAS, GL.GL_TEXTURE_2D, id);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL2ES3.GL_R8, ATLAS_SIZE, ATLAS_SIZE, 0, GL2ES2.GL_RED,
				GL.GL_UNSIGNED_BYTE, null);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return id;
	}

	private int createDummyWhiteTexture(final GL4 gl, final GL4StateTracker state) {
		gl.glGenTextures(1, singleId, 0);
		final int id = singleId[0];
		final ByteBuffer white = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
		white.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255).flip();
		state.bindTexture(TEX_UNIT_SCENE, GL.GL_TEXTURE_2D, id);
		gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, 1, 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, white);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
		return id;
	}

	private int createDummyShadowTexture(final GL4 gl, final GL4StateTracker state) {
		gl.glGenTextures(1, singleId, 0);
		final int id = singleId[0];
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, id);
		gl.glTexImage3D(GL2ES3.GL_TEXTURE_2D_ARRAY, 0, GL.GL_DEPTH_COMPONENT24, 1, 1, 1, 0,
				GL2ES2.GL_DEPTH_COMPONENT, GL.GL_UNSIGNED_INT, null);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_S, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL.GL_TEXTURE_WRAP_T, GL2ES2.GL_CLAMP_TO_BORDER);
		gl.glTexParameterfv(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_BORDER_COLOR, WHITE_BORDER, 0);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_MODE,
				GL2ES2.GL_COMPARE_REF_TO_TEXTURE);
		gl.glTexParameteri(GL2ES3.GL_TEXTURE_2D_ARRAY, GL2ES2.GL_TEXTURE_COMPARE_FUNC, GL.GL_LEQUAL);
		return id;
	}

	private void deleteTexture(final GL4 gl, final int tex) {
		if (tex == 0) return;
		if (stateTracker != null) {
			stateTracker.onTextureDeleted(tex);
		}
		singleId[0] = tex;
		gl.glDeleteTextures(1, singleId, 0);
	}

	// -------------------------------------------------------------------------
	// Utility helpers
	// -------------------------------------------------------------------------

	private void ensureBatchCapacity(final int requiredGlyphs) {
		final int requiredFloats = requiredGlyphs * GLYPH_STRIDE_FLOATS;
		if (requiredFloats <= batchData.length) return;
		batchData = Arrays.copyOf(batchData, Math.max(requiredFloats, batchData.length * 2));
	}

	private static boolean shouldDrawCommand(final boolean cmdTranslucent, final boolean mapOrder,
			final boolean transparentPass, final boolean sliceTranslucent) {
		if (mapOrder) return true;
		if (!transparentPass) return !sliceTranslucent && !cmdTranslucent;
		return sliceTranslucent || cmdTranslucent;
	}

	private static float computePixelsPerModelUnit(final GL4RenderGraph.RenderContext ctx,
			final FrameDescriptor frame) {
		final float envW = frame.worldWidth();
		final float envH = frame.worldHeight();
		if (envW > 0f && envH > 0f) {
			final float ratio = Math.min(ctx.logicalW() / envW, ctx.logicalH() / envH);
			if (Float.isFinite(ratio) && ratio > 1e-6f) return ratio;
		}
		return 1f;
	}

	private static void computeLayerTransform(final LayerDescriptor desc, final float worldW, final float worldH,
			final Matrix4f outModel, final Matrix3f outNormal) {
		outModel.identity();
		if (desc.rotAngleDeg() != 0f) {
			final float cx = desc.offX() + worldW * desc.scaleX() * 0.5f;
			final float cy = desc.offY() - worldH * desc.scaleY() * 0.5f;
			outModel.translate(cx, cy, 0f);
			rotateSafe(outModel, desc.rotAngleDeg(), desc.rotAxisX(), desc.rotAxisY(), desc.rotAxisZ());
			outModel.translate(-cx, -cy, 0f);
		}
		outModel.translate(desc.offX(), desc.offY(), desc.offZ()).scale(desc.scaleX(), desc.scaleY(), desc.scaleZ());
		outModel.normal(outNormal);
		if (!Float.isFinite(outNormal.m00) || !Float.isFinite(outNormal.m11) || !Float.isFinite(outNormal.m22)) {
			outNormal.identity();
		}
	}

	private static void rotateSafe(final Matrix4f target, final float angleDeg, final float ax, final float ay,
			final float az) {
		float x = ax;
		float y = ay;
		float z = az;
		final float lenSq = x * x + y * y + z * z;
		if (lenSq <= 1e-12f || !Float.isFinite(lenSq)) {
			x = 0f;
			y = 0f;
			z = 1f;
		} else if (Math.abs(lenSq - 1f) > 1e-5f) {
			final float inv = (float) (1.0 / Math.sqrt(lenSq));
			x *= inv;
			y *= inv;
			z *= inv;
		}
		target.rotate((float) Math.toRadians(angleDeg), x, y, z);
	}
}
