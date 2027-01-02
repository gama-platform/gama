/*******************************************************************************************************
 *
 * PolylinePass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.renderer.passes;

import java.util.Deque;
import java.util.List;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.api.utils.prefs.GamaPreferences;
import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Renders instanced GPU anti-aliased polyline segments (round/flat/square caps, round/miter/bevel joins, solid/dashed/
 * dotted strokes) into the main 3-attachment MRT framebuffer via pure vertex-shader quad expansion.
 */
public final class PolylinePass implements GL4RenderGraph.LayeredPass {

	private static final int QUAD_VERTEX_COUNT = 6;

	private ShaderLibrary.Program program;
	private ShaderLibrary.Program wboitProgram;
	private int vao;
	private boolean initialized;

	private final Matrix4f layerModel = new Matrix4f();
	private final Matrix3f layerNormalMat = new Matrix3f();
	private final int[] singleId = new int[1];

	/** Compiles {@code polyline.vert}/{@code polyline.frag} and creates the dedicated instanced polyline VAO. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		program = shaders.getOrLoad(gl, "polyline", "polyline.vert", "polyline.frag");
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
		if (ctx == null || layer == null || !hasAnyPolylines(layer)) return;
		renderInternal(ctx, false, false, layer);
	}

	/**
	 * Renders only transparent polyline batches using the lazily compiled {@code WBOIT} shader variant without
	 * modifying framebuffer, depth, or per-buffer blend state.
	 */
	public void renderWboit(final GL4RenderGraph.RenderContext ctx) {
		renderInternal(ctx, true, true, null);
	}

	private static boolean hasAnyPolylines(final GPULayer layer) {
		final LayerDescriptor desc = layer.getDescriptor();
		if (!desc.visible() || desc.alpha() <= 0.01f) return false;
		for (final GPULayer.UploadedSlice slice : layer.getSlices()) {
			if (!slice.polylines().isEmpty()) return true;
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

		final List<GPULayer> layers = singleLayer != null ? null : ctx.scene().getVisibleWorldLayers();
		final int layerCount = singleLayer != null ? 1 : layers.size();
		if (layerCount == 0) return;

		final ShaderLibrary.Program activeProgram;
		if (wboitMode) {
			if (wboitProgram == null) {
				wboitProgram = ctx.shaders().getOrLoad(gl, "polyline_wboit", "polyline.vert", "polyline.frag", "WBOIT");
			}
			activeProgram = wboitProgram;
		} else {
			activeProgram = program;
		}

		final boolean restoreCull = !mapOrder && GamaPreferences.Displays.ONLY_VISIBLE_FACES.getValue();
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		if (!wboitMode) {
			// Depth-test against opaque 3D geometry without writing depth on anti-aliased stroke fringes: prevents
			// corner/join self-notching between adjacent segments and preserves pure surface depth for SSAO/DoF/outlines.
			state.setDepth(!mapOrder, false, GL.GL_LEQUAL);

			// Blend straight alpha onto color attachment 0 only, and mask off MRT normal (1) and halo-mask (2) writes
			// so polyline AA quads never overwrite underlying 3D surface normals (which caused jagged double outlines)
			// or erase object halo masks.
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
			gl.glDisablei(GL.GL_BLEND, 1);
			gl.glDisablei(GL.GL_BLEND, 2);
			gl.glColorMaski(1, false, false, false, false);
			gl.glColorMaski(2, false, false, false, false);
		}

		try {
			state.bindProgram(activeProgram.id());
			state.bindVao(vao);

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

					final List<GPULayer.UploadedPolylines> polylines = slice.polylines();
					boolean layerUboUploaded = false;
					for (int i = 0; i < polylines.size(); i++) {
						final GPULayer.UploadedPolylines batch = polylines.get(i);
						if (batch.segmentCount() <= 0 || batch.segmentVbo() == 0) continue;
						if (!shouldDrawBatch(batch.transparent(), mapOrder, transparentPass, sliceTranslucent)) {
							continue;
						}
						if (!layerUboUploaded) {
							ctx.uniformBuffers().uploadLayer(gl, layerModel, layerNormalMat, effectiveAlpha, zOffset,
									desc.layerId(), 0);
							layerUboUploaded = true;
						}
						// Rebind attributes unconditionally because recycled layer VBO handles may be reused by GL.
						VertexLayouts.configurePolylineVao(gl, batch.segmentVbo());
						gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.segmentCount());
						ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.POLYLINE, batch.segmentCount());
					}
				}
			}
		} finally {
			if (!wboitMode) {
				gl.glColorMaski(1, true, true, true, true);
				gl.glColorMaski(2, true, true, true, true);
				gl.glEnablei(GL.GL_BLEND, 1);
				gl.glEnablei(GL.GL_BLEND, 2);
			}
			state.setCull(restoreCull, GL.GL_BACK, GL.GL_CCW);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		if (gl != null && vao != 0) {
			singleId[0] = vao;
			gl.glDeleteVertexArrays(1, singleId, 0);
		}
		vao = 0;
		program = null;
		wboitProgram = null;
		initialized = false;
	}

	private static boolean shouldDrawBatch(final boolean batchTransparent, final boolean mapOrder,
			final boolean transparentPass, final boolean sliceTranslucent) {
		if (mapOrder) return true;
		if (!transparentPass) return !sliceTranslucent && !batchTransparent;
		return sliceTranslucent || batchTransparent;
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
