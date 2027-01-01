/*******************************************************************************************************
 *
 * FieldPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Zero-VBO GPU height-field and stepped-cell terrain pass ({@code glDrawArraysInstanced(GL_TRIANGLES, 0, 6, cols*rows)}).
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references and zero {@code glGet*} calls. Each cached
 * field stores only a compact {@code GL_R32F} height texture and optional {@code GL_RGBA8} cell color texture.
 * </p>
 */
public final class FieldPass implements GL4RenderGraph.LayeredPass {

	private static final int QUAD_VERTEX_COUNT = 6;
	private static final int TEX_UNIT_HEIGHT = 0;
	private static final int TEX_UNIT_COLOR = 1;
	private static final int TEX_UNIT_SURFACE = 2;
	private static final int TEX_UNIT_SHADOW = 3;
	private static final int TEX_UNIT_ATLAS = 4;

	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };

	private record CacheKey(int layerId, long sliceRevision, int fieldIndex) {}

	private static final class CachedField {
		int cols;
		int rows;
		int heightTex;
		int colorTex;
		boolean colorLinear;
		boolean hasAlpha;
		long uploadedRevision = Long.MIN_VALUE;
		float[] lastHeightsRef;
		int[] lastColorsRef;
		boolean touched;
	}

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program program;
	private ShaderLibrary.Program wboitProgram;
	private int emptyVao;
	private int dummyShadowTex;
	private boolean initialized;

	private final Map<CacheKey, CachedField> cache = new HashMap<>();
	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix3f layerNormalMat = new Matrix3f();
	private final int[] singleId = new int[1];

	private FloatBuffer heightScratch;
	private IntBuffer colorScratch;

	/** Compiles {@code field.vert}/{@code field.frag}, binds fixed sampler units, and creates the empty core VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;
		program = shaders.getOrLoad(gl, "field", "field.vert", "field.frag");
		state.bindProgram(program.id());
		program.setInt(gl, "uHeightTex", TEX_UNIT_HEIGHT);
		program.setInt(gl, "uColorTex", TEX_UNIT_COLOR);
		program.setInt(gl, "uSurfaceTex", TEX_UNIT_SURFACE);
		program.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
		program.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		state.bindProgram(0);

		dummyShadowTex = createDummyShadowTexture(gl, state);
		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];
		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass) {
		renderInternal(ctx, transparentPass, false, null);
	}

	/** Marks cached field textures untouched before per-layer map-order draws begin. */
	public void beginMapOrderFrame() {
		for (final CachedField entry : cache.values()) {
			entry.touched = false;
		}
	}

	/** Evicts field textures not referenced by any layer drawn during the map-order frame. */
	public void endMapOrderFrame(final GL4 gl, final GL4StateTracker state) {
		if (!cache.isEmpty()) {
			evictUntouched(gl, state);
		}
	}

	@Override
	public void renderLayer(final GL4RenderGraph.RenderContext ctx, final GPULayer layer) {
		if (ctx == null || layer == null || !hasAnyField(layer)) return;
		renderInternal(ctx, false, false, layer);
	}

	/**
	 * Renders only transparent height-field batches using the lazily compiled {@code WBOIT} shader variant without
	 * modifying framebuffer, depth, blend state, or cache eviction state.
	 */
	public void renderWboit(final GL4RenderGraph.RenderContext ctx) {
		renderInternal(ctx, true, true, null);
	}

	private static boolean hasAnyField(final GPULayer layer) {
		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return false;
		for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
			final LayerPacket.FieldData[] fields = slice.fields();
			if (fields != null && fields.length > 0) return true;
		}
		return false;
	}

	private void renderInternal(final GL4RenderGraph.RenderContext ctx, final boolean transparentPass,
			final boolean wboitMode, final GPULayer singleLayer) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FrameDescriptor frame = ctx.frame();
		if (frame == null) return;

		final boolean mapOrder = !wboitMode && frame.mapOrder();
		if (mapOrder && transparentPass) return;

		final boolean manageEviction = singleLayer == null && !transparentPass && !wboitMode;
		// Mark cached entries untouched at the start of the first pass so stale layers/slices evict even in map/OIT mode.
		if (manageEviction) {
			for (final CachedField entry : cache.values()) {
				entry.touched = false;
			}
		}

		final List<GPULayer> layers = singleLayer != null ? null : ctx.scene().getVisibleWorldLayers();
		final int layerCount = singleLayer != null ? 1 : layers.size();
		if (layerCount == 0) {
			if (manageEviction && !cache.isEmpty()) {
				evictUntouched(gl, state);
			}
			return;
		}

		final ShaderLibrary.Program activeProgram;
		if (wboitMode) {
			if (wboitProgram == null) {
				wboitProgram = ctx.shaders().getOrLoad(gl, "field_wboit", "field.vert", "field.frag", "WBOIT");
				state.bindProgram(wboitProgram.id());
				wboitProgram.setInt(gl, "uHeightTex", TEX_UNIT_HEIGHT);
				wboitProgram.setInt(gl, "uColorTex", TEX_UNIT_COLOR);
				wboitProgram.setInt(gl, "uSurfaceTex", TEX_UNIT_SURFACE);
				wboitProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
				wboitProgram.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
			}
			activeProgram = wboitProgram;
		} else {
			activeProgram = program;
		}

		final TextureAtlasManager textures = ctx.textures();
		final int neutralTex = textures.getNeutralTextureId();
		final int shadowTex = ctx.framebuffers().getShadowTex();

		// Keep every sampler unit bound to a valid target-matching texture for macOS GL 4.1 Core completeness.
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, shadowTex != 0 ? shadowTex : dummyShadowTex);
		state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());

		final boolean restoreCull = !mapOrder && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		if (!wboitMode) {
			if (mapOrder) {
				state.setDepth(false, false, GL.GL_LEQUAL);
			} else if (transparentPass) {
				state.setDepth(true, false, GL.GL_LEQUAL);
			} else {
				state.setDepth(true, true, GL.GL_LEQUAL);
			}

			// Blend color attachment 0 only so AA borders/wireframes blend cleanly without corrupting normal/halo MRTs.
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			gl.glDisablei(GL.GL_BLEND, 1);
			gl.glDisablei(GL.GL_BLEND, 2);
		}

		try {
			state.bindProgram(activeProgram.id());
			state.bindVao(emptyVao);

			for (int layerIdx = 0; layerIdx < layerCount; layerIdx++) {
				final GPULayer layer = singleLayer != null ? singleLayer : layers.get(layerIdx);
				final LayerDescriptor desc = layer.getDescriptor();
				if (!desc.visible()) continue;

				final boolean layerHiddenByAlpha = desc.alpha() <= 0.01f;
				final boolean layerTranslucent = desc.alpha() < 0.9999f;
				computeLayerTransform(desc, frame.worldWidth(), frame.worldHeight(), layerModel, layerNormalMat);
				final float zOffset = frame.zFightingEnabled() && !mapOrder
						? desc.order() * frame.zFactor() * Math.max(1f, frame.maxEnvDim()) * 1e-3f : 0f;

				final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
				final boolean nonTrace = slices.size() <= 1 && desc.traceCapacity() <= 0;
				int sliceIdx = 0;
				for (final GPULayer.UploadedSlice slice : slices) {
					final float fadeAlpha = layer.sliceFadeAlpha(sliceIdx++);
					final float effectiveAlpha = desc.alpha() * fadeAlpha;
					if (layerHiddenByAlpha || effectiveAlpha <= 0.01f) continue;

					final LayerPacket.FieldData[] fields = slice.fields();
					if (fields == null || fields.length == 0) continue;

					boolean layerUboUploaded = false;
					final boolean sliceTranslucent = layerTranslucent || fadeAlpha < 0.9999f;
					final long keyRevision = nonTrace ? -1L : slice.revision();

					for (int fi = 0; fi < fields.length; fi++) {
						final LayerPacket.FieldData field = fields[fi];
						if (!isValidField(field)) continue;

						final CacheKey key = new CacheKey(desc.layerId(), keyRevision, fi);
						final CachedField cached = ensureCached(gl, state, key, field, slice.revision());
						cached.touched = true;

						final int border = field.borderRgba();
						final boolean borderTranslucent = border != 0 && ((border >>> 24) & 0xFF) < 255;
						final boolean fieldTranslucent = cached.hasAlpha || borderTranslucent;
						if (!shouldDrawField(fieldTranslucent, mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}

						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}

						bindAndDrawField(gl, state, activeProgram, textures, neutralTex, field, cached);
						ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.FIELD, field.cols() * field.rows());
					}
				}
			}
		} finally {
			if (manageEviction) {
				evictUntouched(gl, state);
			}
			if (!wboitMode) {
				gl.glEnablei(GL.GL_BLEND, 1);
				gl.glEnablei(GL.GL_BLEND, 2);
			}
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	/**
	 * Returns the cached {@code GL_R32F} height texture for a field already uploaded by this pass, or {@code 0} if
	 * absent. Allows {@link PickingPass} to render displaced height-fields with holes without duplicating textures.
	 */
	public int getHeightTexture(final int layerId, final long sliceRevision, final boolean nonTrace,
			final int fieldIndex) {
		final CachedField entry = cache.get(new CacheKey(layerId, nonTrace ? -1L : sliceRevision, fieldIndex));
		return entry != null ? entry.heightTex : 0;
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null) {
			for (final CachedField entry : cache.values()) {
				deleteCachedTextures(gl, stateTracker, entry);
			}
			if (emptyVao != 0) {
				singleId[0] = emptyVao;
				gl.glDeleteVertexArrays(1, singleId, 0);
			}
			if (dummyShadowTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyShadowTex);
				}
				singleId[0] = dummyShadowTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		cache.clear();
		emptyVao = 0;
		dummyShadowTex = 0;
		heightScratch = null;
		colorScratch = null;
		program = null;
		wboitProgram = null;
		stateTracker = null;
		initialized = false;
	}

	private void bindAndDrawField(final GL4 gl, final GL4StateTracker state, final ShaderLibrary.Program activeProgram,
			final TextureAtlasManager textures, final int neutralTex, final LayerPacket.FieldData field,
			final CachedField cached) {
		state.bindTexture(TEX_UNIT_HEIGHT, GL.GL_TEXTURE_2D, cached.heightTex);

		final boolean useColorTex = cached.colorTex != 0;
		state.bindTexture(TEX_UNIT_COLOR, GL.GL_TEXTURE_2D, useColorTex ? cached.colorTex : neutralTex);

		final TextureAtlasManager.TextureHandle surf = field.textureAssetId() > 0
				? textures.get(field.textureAssetId()) : null;
		final boolean useSurfaceTex = surf != null;
		final boolean useAtlas = useSurfaceTex && surf.isAtlas();
		state.bindTexture(TEX_UNIT_SURFACE, GL.GL_TEXTURE_2D,
				useSurfaceTex && !useAtlas ? surf.glTextureId() : neutralTex);

		final boolean hasAbove = Float.isFinite(field.above());
		final int border = field.borderRgba();

		activeProgram.setInt(gl, "uCols", field.cols());
		activeProgram.setInt(gl, "uRows", field.rows());
		activeProgram.setVec2(gl, "uWorldSize", field.worldWidth(), field.worldHeight());
		activeProgram.setFloat(gl, "uZScale", field.zScale());
		activeProgram.setFloat(gl, "uAbove", hasAbove ? field.above() : 0f);
		activeProgram.setInt(gl, "uHasAbove", hasAbove ? 1 : 0);
		activeProgram.setInt(gl, "uTriangulated", field.triangulated() ? 1 : 0);
		activeProgram.setInt(gl, "uWireframe", field.wireframe() ? 1 : 0);
		activeProgram.setInt(gl, "uLit", field.lit() ? 1 : 0);
		activeProgram.setInt(gl, "uUseColorTex", useColorTex ? 1 : 0);
		activeProgram.setInt(gl, "uUseSurfaceTex", useSurfaceTex ? 1 : 0);
		if (useAtlas) {
			activeProgram.setInt(gl, "uUseAtlas", 1);
			activeProgram.setFloat(gl, "uAtlasLayer", surf.atlasLayer());
			activeProgram.setVec4(gl, "uAtlasUvRect", surf.u0(), surf.v0(), surf.uScale(), surf.vScale());
		} else {
			activeProgram.setInt(gl, "uUseAtlas", 0);
			activeProgram.setFloat(gl, "uAtlasLayer", 0f);
			activeProgram.setVec4(gl, "uAtlasUvRect", 0f, 0f, 1f, 1f);
		}
		activeProgram.setVec4(gl, "uBorderColor",
				(border & 0xFF) / 255f,
				((border >>> 8) & 0xFF) / 255f,
				((border >>> 16) & 0xFF) / 255f,
				((border >>> 24) & 0xFF) / 255f);
		activeProgram.setFloat(gl, "uIsolineStep", Math.max(0f, field.isolineStep()));

		gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, field.cols() * field.rows());
	}

	private CachedField ensureCached(final GL4 gl, final GL4StateTracker state, final CacheKey key,
			final LayerPacket.FieldData field, final long sliceRevision) {
		CachedField entry = cache.get(key);
		if (entry == null) {
			entry = new CachedField();
			cache.put(key, entry);
		}

		final int cols = field.cols();
		final int rows = field.rows();
		final int cellCount = cols * rows;
		final boolean dimsChanged = entry.cols != cols || entry.rows != rows;
		final boolean revisionChanged = entry.uploadedRevision != sliceRevision;
		final boolean wantLinear = field.triangulated();

		if (dimsChanged || entry.heightTex == 0 || revisionChanged || entry.lastHeightsRef != field.heights()) {
			final FloatBuffer hBuf = acquireHeightScratch(cellCount);
			hBuf.clear();
			hBuf.put(field.heights(), 0, cellCount);
			hBuf.flip();

			if (entry.heightTex == 0) {
				gl.glGenTextures(1, singleId, 0);
				entry.heightTex = singleId[0];
				state.bindTexture(TEX_UNIT_HEIGHT, GL.GL_TEXTURE_2D, entry.heightTex);
				configureBaseTextureParams(gl, GL.GL_NEAREST);
				gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL2ES3.GL_R32F, cols, rows, 0, GL2ES2.GL_RED, GL.GL_FLOAT, hBuf);
			} else {
				state.bindTexture(TEX_UNIT_HEIGHT, GL.GL_TEXTURE_2D, entry.heightTex);
				if (dimsChanged) {
					gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL2ES3.GL_R32F, cols, rows, 0, GL2ES2.GL_RED, GL.GL_FLOAT,
							hBuf);
				} else {
					gl.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, cols, rows, GL2ES2.GL_RED, GL.GL_FLOAT, hBuf);
				}
			}
			entry.lastHeightsRef = field.heights();
		}

		final int[] colors = field.optColorsRgba();
		final boolean hasColors = colors != null && colors.length >= cellCount;
		if (hasColors) {
			if (dimsChanged || entry.colorTex == 0 || revisionChanged || entry.lastColorsRef != colors) {
				final IntBuffer cBuf = acquireColorScratch(cellCount);
				cBuf.clear();
				cBuf.put(colors, 0, cellCount);
				cBuf.flip();

				boolean anyTranslucent = false;
				for (int i = 0; i < cellCount; i++) {
					if (((colors[i] >>> 24) & 0xFF) < 255) {
						anyTranslucent = true;
						break;
					}
				}
				entry.hasAlpha = anyTranslucent;

				final int filter = wantLinear ? GL.GL_LINEAR : GL.GL_NEAREST;
				if (entry.colorTex == 0) {
					gl.glGenTextures(1, singleId, 0);
					entry.colorTex = singleId[0];
					state.bindTexture(TEX_UNIT_COLOR, GL.GL_TEXTURE_2D, entry.colorTex);
					configureBaseTextureParams(gl, filter);
					gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, cols, rows, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE,
							cBuf);
				} else {
					state.bindTexture(TEX_UNIT_COLOR, GL.GL_TEXTURE_2D, entry.colorTex);
					if (entry.colorLinear != wantLinear) {
						gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
						gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
					}
					if (dimsChanged) {
						gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA8, cols, rows, 0, GL.GL_RGBA,
								GL.GL_UNSIGNED_BYTE, cBuf);
					} else {
						gl.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, cols, rows, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE,
								cBuf);
					}
				}
				entry.colorLinear = wantLinear;
				entry.lastColorsRef = colors;
			} else if (entry.colorLinear != wantLinear) {
				state.bindTexture(TEX_UNIT_COLOR, GL.GL_TEXTURE_2D, entry.colorTex);
				final int filter = wantLinear ? GL.GL_LINEAR : GL.GL_NEAREST;
				gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
				gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
				entry.colorLinear = wantLinear;
			}
		} else {
			if (entry.colorTex != 0) {
				state.onTextureDeleted(entry.colorTex);
				singleId[0] = entry.colorTex;
				gl.glDeleteTextures(1, singleId, 0);
				entry.colorTex = 0;
			}
			entry.hasAlpha = false;
			entry.lastColorsRef = null;
		}

		entry.cols = cols;
		entry.rows = rows;
		entry.uploadedRevision = sliceRevision;
		return entry;
	}

	private void evictUntouched(final GL4 gl, final GL4StateTracker state) {
		final Iterator<Map.Entry<CacheKey, CachedField>> it = cache.entrySet().iterator();
		while (it.hasNext()) {
			final CachedField entry = it.next().getValue();
			if (!entry.touched) {
				deleteCachedTextures(gl, state, entry);
				it.remove();
			}
		}
	}

	private void deleteCachedTextures(final GL4 gl, final GL4StateTracker state, final CachedField entry) {
		if (entry.heightTex != 0) {
			if (state != null) {
				state.onTextureDeleted(entry.heightTex);
			}
			singleId[0] = entry.heightTex;
			gl.glDeleteTextures(1, singleId, 0);
			entry.heightTex = 0;
		}
		if (entry.colorTex != 0) {
			if (state != null) {
				state.onTextureDeleted(entry.colorTex);
			}
			singleId[0] = entry.colorTex;
			gl.glDeleteTextures(1, singleId, 0);
			entry.colorTex = 0;
		}
		entry.lastHeightsRef = null;
		entry.lastColorsRef = null;
	}

	private FloatBuffer acquireHeightScratch(final int requiredFloats) {
		if (heightScratch == null || heightScratch.capacity() < requiredFloats) {
			heightScratch = ByteBuffer.allocateDirect(Math.multiplyExact(requiredFloats, Float.BYTES))
					.order(ByteOrder.nativeOrder()).asFloatBuffer();
		}
		return heightScratch;
	}

	private IntBuffer acquireColorScratch(final int requiredInts) {
		if (colorScratch == null || colorScratch.capacity() < requiredInts) {
			colorScratch = ByteBuffer.allocateDirect(Math.multiplyExact(requiredInts, Integer.BYTES))
					.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
		}
		return colorScratch;
	}

	private static boolean isValidField(final LayerPacket.FieldData field) {
		if (field == null || field.cols() <= 0 || field.rows() <= 0 || field.heights() == null) return false;
		final long total = (long) field.cols() * field.rows();
		return total <= Integer.MAX_VALUE && field.heights().length >= total;
	}

	private static void configureBaseTextureParams(final GL4 gl, final int filter) {
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL2ES3.GL_TEXTURE_BASE_LEVEL, 0);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL2ES3.GL_TEXTURE_MAX_LEVEL, 0);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
		gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
	}

	private static int createDummyShadowTexture(final GL4 gl, final GL4StateTracker state) {
		final int[] tex = new int[1];
		gl.glGenTextures(1, tex, 0);
		final int id = tex[0];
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

	private static boolean shouldDrawField(final boolean fieldTranslucent, final boolean mapOrder,
			final boolean transparentPass, final boolean sliceTranslucent) {
		if (mapOrder) return true;
		if (!transparentPass) return !sliceTranslucent && !fieldTranslucent;
		return sliceTranslucent || fieldTranslucent;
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
