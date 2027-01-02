/*******************************************************************************************************
 *
 * OverlayPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.GL4Diagnostics;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.GPUMemoryArena;
import gama.ui.display.opengl4.gpu.MeshLibrary;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.gpu.TextureAtlasManager;
import gama.ui.display.opengl4.gpu.VertexLayouts;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.protocol.LayerPacket;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;
import gama.ui.display.opengl4.renderer.GPULayer;

/**
 * Renders world-space HUD helpers (ROI selection box, rotation pivot sphere), screen-space overlay/chart layers
 * (rounded panels, image quads, optional shapes/polylines/SDF2Ds, and screen text), FPS counter, and interactive
 * keystone corner marks into {@code resolvedFbo} attachment 0.
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references and zero {@code glGet*} calls.
 * </p>
 */
public final class OverlayPass implements GL4RenderGraph.ScenePass {

	private static final int TEX_UNIT_DIFFUSE = 0;
	private static final int TEX_UNIT_ATLAS = 1;
	private static final int TEX_UNIT_SHADOW = 3;
	private static final int QUAD_VERTEX_COUNT = 6;

	private static final int WHITE_RGBA = VertexLayouts.packRgba8(255, 255, 255, 255);
	private static final int ROI_FILL_RGBA = VertexLayouts.packRgba8(0, 128, 0, 38); // (0, 0.5, 0, 0.15)
	private static final int ROI_BORDER_RGBA = VertexLayouts.packRgba8(0, 0, 0, 255);
	private static final int ROT_HUB_RGBA = VertexLayouts.packRgba8(216, 224, 236, 138);
	private static final int ROT_AXIS_POS_X_RGBA = VertexLayouts.packRgba8(224, 76, 38, 168);
	private static final int ROT_AXIS_NEG_X_RGBA = VertexLayouts.packRgba8(224, 92, 58, 108);
	private static final int ROT_AXIS_POS_Y_RGBA = VertexLayouts.packRgba8(246, 168, 42, 168);
	private static final int ROT_AXIS_NEG_Y_RGBA = VertexLayouts.packRgba8(246, 178, 68, 108);
	private static final int ROT_AXIS_POS_Z_RGBA = VertexLayouts.packRgba8(36, 132, 214, 168);
	private static final int ROT_AXIS_NEG_Z_RGBA = VertexLayouts.packRgba8(62, 152, 224, 108);
	private static final float HALF_PI = (float) (Math.PI * 0.5);
	private static final float PI = (float) Math.PI;
	private static final int FPS_BG_RGBA = VertexLayouts.packRgba8(16, 16, 16, 180);
	private static final int KS_SELECTED_RGBA = VertexLayouts.packRgba8(217, 64, 64, 210);
	private static final int KS_HOVERED_RGBA = VertexLayouts.packRgba8(51, 128, 217, 210);
	private static final int KS_IDLE_RGBA = VertexLayouts.packRgba8(20, 20, 20, 185);
	private static final int ANCHOR_HALO_RGBA = VertexLayouts.packRgba8(16, 24, 38, 178);
	private static final int ANCHOR_IDLE_RGBA = VertexLayouts.packRgba8(244, 249, 255, 238);
	private static final int ANCHOR_ACTIVE_RGBA = VertexLayouts.packRgba8(32, 206, 232, 255);
	private static final int AXIS_X_RGBA = VertexLayouts.packRgba8(217, 72, 33, 255);
	private static final int AXIS_Y_RGBA = VertexLayouts.packRgba8(244, 165, 40, 255);
	private static final int AXIS_Z_RGBA = VertexLayouts.packRgba8(22, 94, 147, 255);
	private static final float DEFAULT_AXIS_SCALE = 0.15f;
	private static final float[] WHITE_BORDER = { 1f, 1f, 1f, 1f };

	// Unit box [−0.5, 0.5] × [−0.5, 0.5] × [0, 1] edge pairs matching MeshLibrary.MESH_CUBE.
	private static final float[] UNIT_BOX_EDGES = {
			// bottom rectangle (z = 0)
			-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f,
			0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f,
			0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f,
			-0.5f, 0.5f, 0f, -0.5f, -0.5f, 0f,
			// top rectangle (z = 1)
			-0.5f, -0.5f, 1f, 0.5f, -0.5f, 1f,
			0.5f, -0.5f, 1f, 0.5f, 0.5f, 1f,
			0.5f, 0.5f, 1f, -0.5f, 0.5f, 1f,
			-0.5f, 0.5f, 1f, -0.5f, -0.5f, 1f,
			// vertical edges
			-0.5f, -0.5f, 0f, -0.5f, -0.5f, 1f,
			0.5f, -0.5f, 0f, 0.5f, -0.5f, 1f,
			0.5f, 0.5f, 0f, 0.5f, 0.5f, 1f,
			-0.5f, 0.5f, 0f, -0.5f, 0.5f, 1f
	};

	private static final class InstancedSlabVao {
		final int vao;
		long slabGeneration = -1L;

		InstancedSlabVao(final int vao) {
			this.vao = vao;
		}
	}

	private final TextPass textPass;
	private final Chart3DPass chart3DPass;
	private final Map<Integer, InstancedSlabVao> instancedVaos = new HashMap<>();
	private final int[] singleId = new int[1];

	private GL4StateTracker stateTracker;
	private ShaderLibrary.Program overlayProgram;
	private ShaderLibrary.Program sceneMergedProgram;
	private ShaderLibrary.Program sceneInstancedProgram;
	private ShaderLibrary.Program polyProgram;
	private ShaderLibrary.Program sdfProgram;

	private int emptyVao;
	private int boxEdgeVao;
	private int boxEdgeVbo;
	private int polyVao;
	private int sdfVao;
	private int dummyShadowTex;
	private boolean initialized;

	// Lightweight smoothed FPS tracker derived from RenderContext.timeSeconds().
	private float lastTimeSeconds = -1f;
	private float smoothedFps;
	private int lastDisplayedFps = -1;
	private String cachedFpsText = "FPS: --";

	// Cached unlit FrameDescriptor copy used only when a screen layer contains scene meshes/polylines/SDF2Ds.
	private FrameDescriptor cachedWorldFrameRef;
	private FrameDescriptor cachedScreenFrame;

	private final Matrix4f screenOrtho = new Matrix4f();
	private final Matrix4f invScreenOrtho = new Matrix4f();
	private final Matrix4f identityMat4 = new Matrix4f();
	private final Matrix4f modelMat = new Matrix4f();
	private final Matrix4f quadMat = new Matrix4f();
	private final Matrix4f scratchViewModel = new Matrix4f();
	private final Matrix3f normalMat = new Matrix3f();
	private final Vector4f scratchClip = new Vector4f();
	private final int[] gizmoOrder = new int[7];
	private final float[] gizmoViewZ = new float[7];

	/** Creates an overlay pass delegating screen and HUD text rendering to {@code textPass}. */
	public OverlayPass(final TextPass textPass) {
		this.textPass = textPass;
		this.chart3DPass = new Chart3DPass(textPass);
	}

	/** Compiles the lightweight {@code overlay} shader and allocates shared overlay helper VAOs/buffers. */
	public void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		this.stateTracker = state;

		overlayProgram = shaders.getOrLoad(gl, "overlay", "overlay.vert", "overlay.frag");
		state.bindProgram(overlayProgram.id());
		overlayProgram.setInt(gl, "uTexture", TEX_UNIT_DIFFUSE);
		overlayProgram.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		state.bindProgram(0);

		gl.glGenVertexArrays(1, singleId, 0);
		emptyVao = singleId[0];

		gl.glGenVertexArrays(1, singleId, 0);
		boxEdgeVao = singleId[0];
		gl.glGenBuffers(1, singleId, 0);
		boxEdgeVbo = singleId[0];
		final FloatBuffer edges = ByteBuffer.allocateDirect(UNIT_BOX_EDGES.length * Float.BYTES)
				.order(ByteOrder.nativeOrder()).asFloatBuffer();
		edges.put(UNIT_BOX_EDGES).flip();
		state.bindVao(boxEdgeVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, boxEdgeVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, UNIT_BOX_EDGES.length * Float.BYTES, edges, GL2ES2.GL_STATIC_DRAW);
		gl.glEnableVertexAttribArray(VertexLayouts.ATTR_MESH_POS);
		gl.glVertexAttribPointer(VertexLayouts.ATTR_MESH_POS, 3, GL.GL_FLOAT, false, 3 * Float.BYTES, 0L);

		initialized = true;
	}

	@Override
	public void render(final GL4RenderGraph.RenderContext ctx) {
		if (ctx == null || ctx.frame() == null) return;
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final FrameDescriptor frame = ctx.frame();
		updateFps(ctx.timeSeconds());

		final List<GPULayer> screenLayers = ctx.scene().getVisibleScreenLayers();
		// Axis labels follow the world axes, which are hidden while the six-axis rotation helper is displayed.
		final boolean drawAxisLabels = frame.drawEnv() && textPass != null && !frame.drawRotationHelper();
		final boolean drawAny = frame.drawRoi() || frame.drawRotationHelper() || drawAxisLabels
				|| !screenLayers.isEmpty() || frame.showFps() || ctx.keystoneShowHelper();
		if (!drawAny) return;

		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);

		// 1. World-space HUD helpers drawn with world viewProj.
		if (frame.drawRoi()) {
			drawRoiBox(ctx, frame);
		}
		if (frame.drawRotationHelper()) {
			drawRotationHelperAxes(ctx, frame);
		}

		final int logicalW = Math.max(1, ctx.logicalW());
		final int logicalH = Math.max(1, ctx.logicalH());
		final float dpiScale = Math.max(1f, ctx.dpiScale());
		screenOrtho.setOrtho(0f, logicalW, logicalH, 0f, -1000f, 1000f);
		screenOrtho.invert(invScreenOrtho);

		if (drawAxisLabels) {
			drawWorldAxisLabels(ctx, frame, logicalW, logicalH);
			state.setDepth(false, false, GL.GL_LEQUAL);
			state.setCull(false, GL.GL_BACK, GL.GL_CCW);
			state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
					GL.GL_ONE_MINUS_SRC_ALPHA);
		}

		// 2. Screen-space overlay and chart layers in top-down logical pixels.
		boolean frameUboOverridden = false;
		try {
			for (int i = 0; i < screenLayers.size(); i++) {
				final GPULayer layer = screenLayers.get(i);
				final LayerDescriptor desc = layer.getDescriptor();
				if (!desc.visible() || desc.alpha() <= 0.01f) continue;

				final int pipTex = ctx.getPipTexture(desc.layerId());
				if (pipTex != 0 && desc.screenW() > 0 && desc.screenH() > 0) {
					final float cornerRadius = desc.rounded()
							? Math.min(12f, Math.min(desc.screenW(), desc.screenH()) * 0.25f) : 0f;
					final float borderPx = ((desc.borderRgba() >>> 24) & 0xFF) > 0 ? dpiScale * 1.5f : 0f;
					drawRoundedPipPanel(ctx, pipTex, desc.screenX(), desc.screenY(), desc.screenW(), desc.screenH(),
							applyAlpha(WHITE_RGBA, desc.alpha()), applyAlpha(desc.borderRgba(), desc.alpha()),
							cornerRadius, borderPx);
				} else if ((desc.bgRgba() != 0 || desc.borderRgba() != 0) && desc.screenW() > 0 && desc.screenH() > 0) {
					final float cornerRadius = desc.rounded()
							? Math.min(12f, Math.min(desc.screenW(), desc.screenH()) * 0.25f) : 0f;
					final float borderPx = ((desc.borderRgba() >>> 24) & 0xFF) > 0 ? dpiScale : 0f;
					drawRoundedPanel(ctx, desc.screenX(), desc.screenY(), desc.screenW(), desc.screenH(),
							applyAlpha(desc.bgRgba(), desc.alpha()), applyAlpha(desc.borderRgba(), desc.alpha()),
							cornerRadius, borderPx);
				}

				final float sx = desc.contentIsScreen() ? 1f
						: (frame.worldWidth() > 0f ? (float) desc.screenW() / frame.worldWidth() : 1f);
				final float sy = desc.contentIsScreen() ? 1f
						: (frame.worldHeight() > 0f ? (float) desc.screenH() / frame.worldHeight() : 1f);
				modelMat.identity().translate(desc.screenX(), desc.screenY(), 0f).scale(sx, -sy, 1f);

				final Deque<GPULayer.UploadedSlice> slices = layer.getSlices();
				int sliceIdx = 0;
				for (final GPULayer.UploadedSlice slice : slices) {
					final float effectiveAlpha = desc.alpha() * layer.sliceFadeAlpha(sliceIdx++);
					if (effectiveAlpha <= 0.01f) continue;

					final boolean hasSceneGeom = !slice.meshes().isEmpty() || !slice.instances().isEmpty()
							|| !slice.polylines().isEmpty() || !slice.sdf2Ds().isEmpty();
					if (hasSceneGeom) {
						if (!frameUboOverridden) {
							uploadScreenFrameUbo(ctx, frame, logicalW, logicalH, dpiScale);
							frameUboOverridden = true;
						}
						renderScreenSliceGeometry(ctx, desc, slice, effectiveAlpha);
					}

					final LayerPacket.ImageQuad[] quads = slice.imageQuads();
					if (quads != null && quads.length > 0) {
						for (final LayerPacket.ImageQuad quad : quads) {
							if (quad == null) continue;
							drawScreenImageQuad(ctx, quad, effectiveAlpha);
						}
					}

					if (slice.chart3D() != null && !slice.chart3D().isEmpty()) {
						chart3DPass.render(ctx, desc, slice.chart3D(), this);
					}
				}

				if (textPass != null) {
					textPass.renderScreenTexts(ctx, layer);
					// TextPass leaves its own state active; restore unlit overlay state for subsequent panels/HUD.
					state.setDepth(false, false, GL.GL_LEQUAL);
					state.setCull(false, GL.GL_BACK, GL.GL_CCW);
					state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
							GL.GL_ONE_MINUS_SRC_ALPHA);
				}

				if (desc.showCornerAnchors() && desc.screenW() > 0 && desc.screenH() > 0) {
					drawCornerResizeAnchors(ctx, desc.screenX(), desc.screenY(), desc.screenW(), desc.screenH(),
							desc.activeCorner(), desc.alpha());
				}
			}
		} finally {
			if (frameUboOverridden) {
				ctx.uniformBuffers().uploadFrame(gl, ctx.view(), ctx.projection(), ctx.viewProj(), ctx.invViewProj(),
						ctx.camera(), frame, ctx.physW(), ctx.physH(), logicalW, logicalH, dpiScale, ctx.timeSeconds(),
						ctx.effectiveZNear(), false);
			}
		}

		// 3. FPS counter badge in top-left corner.
		if (frame.showFps() && textPass != null) {
			final float pillW = Math.max(68f, cachedFpsText.length() * 8f + 14f);
			final float pillH = 22f;
			drawRoundedPanel(ctx, 8f, 8f, pillW, pillH, FPS_BG_RGBA, 0, 4f, 0f);
			textPass.renderHudText(ctx, cachedFpsText, 15f, 12f, WHITE_RGBA, 11f);
		}

		// 4. Interactive keystone corner coordinate pills (0=BL, 1=TL, 2=TR, 3=BR).
		if (ctx.keystoneShowHelper()) {
			drawKeystoneMarks(ctx, logicalW, logicalH, dpiScale);
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		chart3DPass.dispose(gl);
		if (gl != null) {
			for (final InstancedSlabVao entry : instancedVaos.values()) {
				deleteVao(gl, entry.vao);
			}
			deleteVao(gl, emptyVao);
			deleteVao(gl, boxEdgeVao);
			deleteVao(gl, polyVao);
			deleteVao(gl, sdfVao);
			if (boxEdgeVbo != 0) {
				singleId[0] = boxEdgeVbo;
				gl.glDeleteBuffers(1, singleId, 0);
			}
			if (dummyShadowTex != 0) {
				if (stateTracker != null) {
					stateTracker.onTextureDeleted(dummyShadowTex);
				}
				singleId[0] = dummyShadowTex;
				gl.glDeleteTextures(1, singleId, 0);
			}
		}
		instancedVaos.clear();
		emptyVao = 0;
		boxEdgeVao = 0;
		boxEdgeVbo = 0;
		polyVao = 0;
		sdfVao = 0;
		dummyShadowTex = 0;
		overlayProgram = null;
		sceneMergedProgram = null;
		sceneInstancedProgram = null;
		polyProgram = null;
		sdfProgram = null;
		stateTracker = null;
		cachedWorldFrameRef = null;
		cachedScreenFrame = null;
		initialized = false;
	}

	// -------------------------------------------------------------------------
	// World HUD helpers
	// -------------------------------------------------------------------------

	private void drawRoiBox(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame) {
		final float sx = Math.abs(frame.roiMaxX() - frame.roiMinX());
		final float sy = Math.abs(frame.roiMaxY() - frame.roiMinY());
		final float sz = Math.max(0.01f, Math.abs(frame.roiMaxZ()));
		if (sx <= 0f && sy <= 0f) return;

		final float cx = (frame.roiMinX() + frame.roiMaxX()) * 0.5f;
		final float cy = (frame.roiMinY() + frame.roiMaxY()) * 0.5f;
		modelMat.identity().translate(cx, cy, 0f).scale(Math.max(0.01f, sx), Math.max(0.01f, sy), sz);

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		bindOverlayDefaultTextures(state, ctx.textures());
		state.bindProgram(overlayProgram.id());
		overlayProgram.setMat4(gl, "uViewProj", ctx.viewProj());
		overlayProgram.setMat4(gl, "uModel", modelMat);
		overlayProgram.setInt(gl, "uMode", 0);

		final MeshLibrary.GPUMesh cube = ctx.meshes().getBuiltIn(MeshLibrary.MESH_CUBE);
		if (cube != null && cube.parts() != null) {
			setColorUniform(gl, overlayProgram, "uColor", ROI_FILL_RGBA);
			for (final MeshLibrary.MeshPart part : cube.parts()) {
				if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
				final GPUMemoryArena.ArenaSlice s = part.slice();
				state.bindVao(s.vao());
				gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, s.indexCount(), GL.GL_UNSIGNED_INT,
						(long) s.firstIndex() * Integer.BYTES, s.baseVertex());
			}
		}

		setColorUniform(gl, overlayProgram, "uColor", ROI_BORDER_RGBA);
		state.bindVao(boxEdgeVao);
		gl.glDrawArrays(GL.GL_LINES, 0, UNIT_BOX_EDGES.length / 3);
	}

	/**
	 * Renders a semi-transparent six-axis 3D coordinate figure ({@code +X, -X, +Y, -Y, +Z, -Z}) with cylindrical shafts,
	 * outward-pointing cone arrowheads, and a central pivot hub sphere at the camera rotation target, sorted
	 * back-to-front in view space so all six translucent arms layer cleanly over one another from any viewing angle.
	 */
	private void drawRotationHelperAxes(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame) {
		final float r = frame.rotHelperRadius();
		if (r <= 0f) return;

		final MeshLibrary.GPUMesh cylMesh = ctx.meshes().getBuiltIn(MeshLibrary.MESH_CYLINDER);
		final MeshLibrary.GPUMesh coneMesh = ctx.meshes().getBuiltIn(MeshLibrary.MESH_CONE);
		final MeshLibrary.GPUMesh sphereMesh = ctx.meshes().getBuiltIn(MeshLibrary.MESH_SPHERE);
		if (cylMesh == null || coneMesh == null) return;

		final float ox = frame.rotHelperX();
		final float oy = frame.rotHelperY();
		final float oz = frame.rotHelperZ();
		final float shaftLen = r * 0.76f;
		final float coneOffset = r * 0.74f;
		final float coneLen = r * 0.26f;
		final float shaftR = Math.max(1e-4f, r * 0.034f);
		final float coneR = Math.max(1e-4f, r * 0.098f);
		final float hubR = Math.max(1e-4f, r * 0.068f);

		// Compute view-space Z of the 6 arm midpoints (0..5) and central hub (6), then insertion-sort farthest-first.
		final Matrix4f view = ctx.view();
		final float mid = r * 0.5f;
		for (int i = 0; i < 7; i++) {
			float mx = ox, my = oy, mz = oz;
			switch (i) {
				case 0 -> mx += mid;  // +X
				case 1 -> mx -= mid;  // -X
				case 2 -> my -= mid;  // GAMA +Y (GL -Y)
				case 3 -> my += mid;  // GAMA -Y (GL +Y)
				case 4 -> mz += mid;  // +Z
				case 5 -> mz -= mid;  // -Z
				default -> {}         // 6: central hub
			}
			gizmoOrder[i] = i;
			gizmoViewZ[i] = view.m02() * mx + view.m12() * my + view.m22() * mz + view.m32();
		}
		for (int i = 1; i < 7; i++) {
			final int keyIdx = gizmoOrder[i];
			final float keyZ = gizmoViewZ[keyIdx];
			int j = i - 1;
			while (j >= 0 && gizmoViewZ[gizmoOrder[j]] > keyZ) {
				gizmoOrder[j + 1] = gizmoOrder[j];
				j--;
			}
			gizmoOrder[j + 1] = keyIdx;
		}

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		bindOverlayDefaultTextures(state, ctx.textures());
		state.bindProgram(overlayProgram.id());
		overlayProgram.setMat4(gl, "uViewProj", ctx.viewProj());
		overlayProgram.setInt(gl, "uMode", 4);
		// Cull back-faces so each semi-transparent cylinder, cone, and hub draws only its front hemisphere.
		state.setCull(true, GL.GL_BACK, GL.GL_CCW);
		try {
			for (int k = 0; k < 7; k++) {
				switch (gizmoOrder[k]) {
					case 0 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, 1f, 0f, 0f, 0f, HALF_PI, shaftR,
							shaftLen, coneOffset, coneR, coneLen, ROT_AXIS_POS_X_RGBA);
					case 1 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, -1f, 0f, 0f, 0f, -HALF_PI, shaftR,
							shaftLen, coneOffset, coneR, coneLen, ROT_AXIS_NEG_X_RGBA);
					case 2 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, 0f, -1f, 0f, HALF_PI, 0f, shaftR,
							shaftLen, coneOffset, coneR, coneLen, ROT_AXIS_POS_Y_RGBA);
					case 3 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, 0f, 1f, 0f, -HALF_PI, 0f, shaftR,
							shaftLen, coneOffset, coneR, coneLen, ROT_AXIS_NEG_Y_RGBA);
					case 4 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, 0f, 0f, 1f, 0f, 0f, shaftR, shaftLen,
							coneOffset, coneR, coneLen, ROT_AXIS_POS_Z_RGBA);
					case 5 -> drawGizmoArm(ctx, cylMesh, coneMesh, ox, oy, oz, 0f, 0f, -1f, PI, 0f, shaftR, shaftLen,
							coneOffset, coneR, coneLen, ROT_AXIS_NEG_Z_RGBA);
					default -> {
						if (sphereMesh != null) {
							// MESH_SPHERE rests on z = 0 centered at (0, 0, 1); shift by -hubR to center on (ox, oy, oz).
							modelMat.identity().translate(ox, oy, oz - hubR).scale(hubR, hubR, hubR);
							drawOverlayShadedMesh(ctx, sphereMesh, modelMat, ROT_HUB_RGBA);
						}
					}
				}
			}
		} finally {
			state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		}
	}

	private void drawGizmoArm(final GL4RenderGraph.RenderContext ctx, final MeshLibrary.GPUMesh cylMesh,
			final MeshLibrary.GPUMesh coneMesh, final float ox, final float oy, final float oz, final float dx,
			final float dy, final float dz, final float rotX, final float rotY, final float shaftR,
			final float shaftLen, final float coneOffset, final float coneR, final float coneLen, final int rgba) {
		modelMat.identity().translate(ox, oy, oz);
		if (rotX != 0f) modelMat.rotateX(rotX);
		if (rotY != 0f) modelMat.rotateY(rotY);
		modelMat.scale(shaftR, shaftR, shaftLen);
		drawOverlayShadedMesh(ctx, cylMesh, modelMat, rgba);

		modelMat.identity().translate(ox + dx * coneOffset, oy + dy * coneOffset, oz + dz * coneOffset);
		if (rotX != 0f) modelMat.rotateX(rotX);
		if (rotY != 0f) modelMat.rotateY(rotY);
		modelMat.scale(coneR, coneR, coneLen);
		drawOverlayShadedMesh(ctx, coneMesh, modelMat, rgba);
	}

	private void drawOverlayShadedMesh(final GL4RenderGraph.RenderContext ctx, final MeshLibrary.GPUMesh mesh,
			final Matrix4f model, final int rgba) {
		if (mesh == null || mesh.parts() == null) return;
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		scratchViewModel.set(ctx.view()).mul(model);
		scratchViewModel.normal(normalMat);
		if (!Float.isFinite(normalMat.m00) || !Float.isFinite(normalMat.m11) || !Float.isFinite(normalMat.m22)) {
			normalMat.identity();
		}
		overlayProgram.setMat4(gl, "uModel", model);
		overlayProgram.setMat3(gl, "uViewNormalMat", normalMat);
		setColorUniform(gl, overlayProgram, "uColor", rgba);
		for (final MeshLibrary.MeshPart part : mesh.parts()) {
			if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
			final GPUMemoryArena.ArenaSlice s = part.slice();
			state.bindVao(s.vao());
			gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, s.indexCount(), GL.GL_UNSIGNED_INT,
					(long) s.firstIndex() * Integer.BYTES, s.baseVertex());
		}
	}

	private void drawWorldAxisLabels(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final int logicalW, final int logicalH) {
		final float maxDim = frame.maxEnvDim() > 0f ? frame.maxEnvDim()
				: Math.max(frame.worldWidth(), frame.worldHeight());
		if (maxDim <= 0f) return;

		final float labelDist = Math.max(1e-3f, maxDim * 0.5f * DEFAULT_AXIS_SCALE * 1.3f);

		drawProjectedAxisLabel(ctx, "X", labelDist, 0f, 0f, AXIS_X_RGBA, logicalW, logicalH);
		drawProjectedAxisLabel(ctx, "Y", 0f, -labelDist, 0f, AXIS_Y_RGBA, logicalW, logicalH);
		drawProjectedAxisLabel(ctx, "Z", 0f, 0f, labelDist, AXIS_Z_RGBA, logicalW, logicalH);
	}

	private void drawProjectedAxisLabel(final GL4RenderGraph.RenderContext ctx, final String label, final float wx,
			final float wy, final float wz, final int rgba, final int logicalW, final int logicalH) {
		scratchClip.set(wx, wy, wz, 1f).mul(ctx.viewProj());
		if (scratchClip.w <= 1e-6f) return;
		final float ndcX = scratchClip.x / scratchClip.w;
		final float ndcY = scratchClip.y / scratchClip.w;
		final float ndcZ = scratchClip.z / scratchClip.w;
		if (ndcZ < -1f || ndcZ > 1f || ndcX < -1.1f || ndcX > 1.1f || ndcY < -1.1f || ndcY > 1.1f) return;

		final float sx = (ndcX * 0.5f + 0.5f) * logicalW - 4f;
		final float sy = (0.5f - ndcY * 0.5f) * logicalH - 6f;
		textPass.renderHudText(ctx, label, sx, sy, rgba, 12f);
	}

	// -------------------------------------------------------------------------
	// Screen panels, images, geometry & keystone marks
	// -------------------------------------------------------------------------

	void drawRoundedPanelPublic(final GL4RenderGraph.RenderContext ctx, final float x, final float y, final float w,
			final float h, final int bgRgba, final int borderRgba, final float cornerRadius,
			final float borderWidthPx) {
		drawRoundedPanel(ctx, x, y, w, h, bgRgba, borderRgba, cornerRadius, borderWidthPx);
	}

	private void drawRoundedPanel(final GL4RenderGraph.RenderContext ctx, final float x, final float y, final float w,
			final float h, final int bgRgba, final int borderRgba, final float cornerRadius,
			final float borderWidthPx) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		modelMat.identity().translate(x, y, 0f);

		bindOverlayDefaultTextures(state, ctx.textures());
		state.bindProgram(overlayProgram.id());
		overlayProgram.setMat4(gl, "uViewProj", screenOrtho);
		overlayProgram.setMat4(gl, "uModel", modelMat);
		overlayProgram.setInt(gl, "uMode", 1);
		overlayProgram.setVec2(gl, "uPanelSize", w, h);
		overlayProgram.setFloat(gl, "uCornerRadius", cornerRadius);
		overlayProgram.setFloat(gl, "uBorderWidthPx", borderWidthPx);
		setColorUniform(gl, overlayProgram, "uColor", bgRgba);
		setColorUniform(gl, overlayProgram, "uBorderColor", borderRgba);

		state.bindVao(emptyVao);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT);
	}

	private void drawRoundedPipPanel(final GL4RenderGraph.RenderContext ctx, final int pipColorTex, final float x,
			final float y, final float w, final float h, final int tintRgba, final int borderRgba,
			final float cornerRadius, final float borderWidthPx) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		modelMat.identity().translate(x, y, 0f);

		bindOverlayDefaultTextures(state, ctx.textures());
		state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, pipColorTex);
		state.bindProgram(overlayProgram.id());
		overlayProgram.setMat4(gl, "uViewProj", screenOrtho);
		overlayProgram.setMat4(gl, "uModel", modelMat);
		overlayProgram.setInt(gl, "uMode", 3);
		overlayProgram.setVec2(gl, "uPanelSize", w, h);
		overlayProgram.setFloat(gl, "uCornerRadius", cornerRadius);
		overlayProgram.setFloat(gl, "uBorderWidthPx", borderWidthPx);
		setColorUniform(gl, overlayProgram, "uColor", tintRgba);
		setColorUniform(gl, overlayProgram, "uBorderColor", borderRgba);

		state.bindVao(emptyVao);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT);
	}

	private void drawScreenImageQuad(final GL4RenderGraph.RenderContext ctx, final LayerPacket.ImageQuad quad,
			final float effectiveAlpha) {
		final MeshLibrary.GPUMesh unitQuad = ctx.meshes().getBuiltIn(MeshLibrary.MESH_UNIT_QUAD);
		if (unitQuad == null || unitQuad.parts() == null || unitQuad.parts().length == 0) return;
		final GPUMemoryArena.ArenaSlice slice = unitQuad.parts()[0].slice();
		if (slice == null || slice.indexCount() <= 0) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final TextureAtlasManager textures = ctx.textures();

		quadMat.set(modelMat).translate(quad.x(), quad.y(), quad.z());
		if (quad.rotAngleDeg() != 0f) {
			rotateSafe(quadMat, quad.rotAngleDeg(), quad.rotAxisX(), quad.rotAxisY(), quad.rotAxisZ());
		}
		// Center the [0,1]x[0,1] unit quad around (quad.x, quad.y) and negate height to cancel modelMat's -sy flip.
		quadMat.scale(quad.width(), -quad.height(), 1f).translate(-0.5f, -0.5f, 0f);

		final TextureAtlasManager.TextureHandle tex = quad.textureAssetId() > 0 ? textures.get(quad.textureAssetId())
				: null;
		final boolean useAtlas = tex != null && tex.isAtlas();
		state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());
		state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D,
				useAtlas ? textures.getNeutralTextureId()
						: (tex != null ? tex.glTextureId() : textures.getNeutralTextureId()));

		final int tint = quad.tintRgba();
		final float tr = (tint & 0xFF) / 255f;
		final float tg = ((tint >>> 8) & 0xFF) / 255f;
		final float tb = ((tint >>> 16) & 0xFF) / 255f;
		final float ta = ((tint >>> 24) & 0xFF) / 255f * quad.alpha() * effectiveAlpha;

		state.bindProgram(overlayProgram.id());
		overlayProgram.setMat4(gl, "uViewProj", screenOrtho);
		overlayProgram.setMat4(gl, "uModel", quadMat);
		overlayProgram.setInt(gl, "uMode", 2);
		overlayProgram.setInt(gl, "uUseAtlas", useAtlas ? 1 : 0);
		overlayProgram.setFloat(gl, "uAtlasLayer", useAtlas ? tex.atlasLayer() : 0f);
		if (useAtlas) {
			overlayProgram.setVec4(gl, "uAtlasUvRect", tex.u0(), tex.v0(), tex.uScale(), tex.vScale());
		} else {
			overlayProgram.setVec4(gl, "uAtlasUvRect", 0f, 0f, 1f, 1f);
		}
		overlayProgram.setVec4(gl, "uColor", tr, tg, tb, ta);

		state.bindVao(slice.vao());
		gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, slice.indexCount(), GL.GL_UNSIGNED_INT,
				(long) slice.firstIndex() * Integer.BYTES, slice.baseVertex());
		ctx.diagnostics().recordDraw(GL4Diagnostics.PassKind.OPAQUE, 1);
	}

	private void renderScreenSliceGeometry(final GL4RenderGraph.RenderContext ctx, final LayerDescriptor desc,
			final GPULayer.UploadedSlice slice, final float effectiveAlpha) {
		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final TextureAtlasManager textures = ctx.textures();

		modelMat.normal(normalMat);
		if (!Float.isFinite(normalMat.m00) || !Float.isFinite(normalMat.m11) || !Float.isFinite(normalMat.m22)) {
			normalMat.identity();
		}
		ctx.uniformBuffers().uploadLayer(gl, modelMat, normalMat, effectiveAlpha, 0f, desc.layerId(), 0);

		final List<GPULayer.UploadedMesh> meshes = slice.meshes();
		if (!meshes.isEmpty()) {
			ensureSceneMergedProgram(gl, ctx.shaders(), state);
			ensureDummyShadowTex(gl, state);
			state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());
			state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, dummyShadowTex);
			state.bindProgram(sceneMergedProgram.id());
			for (int i = 0; i < meshes.size(); i++) {
				final GPULayer.UploadedMesh mesh = meshes.get(i);
				final GPUMemoryArena.ArenaSlice s = mesh.slice();
				if (s == null || s.indexCount() <= 0) continue;
				final boolean textured = mesh.textured() && mesh.textureAssetId() > 0;
				final TextureAtlasManager.TextureHandle tex = textured ? textures.get(mesh.textureAssetId()) : null;
				final boolean useAtlas = tex != null && tex.isAtlas();
				sceneMergedProgram.setInt(gl, "uBatchFlags", textured ? VertexLayouts.FLAG_TEXTURED : 0);
				sceneMergedProgram.setInt(gl, "uForceTextured", textured ? 1 : 0);
				sceneMergedProgram.setInt(gl, "uPremultiplyTex", mesh.premultiplyTex() ? 1 : 0);
				bindSceneTexture(gl, state, sceneMergedProgram, textures, tex, useAtlas, false);
				state.bindVao(s.vao());
				gl.glDrawElementsBaseVertex(GL.GL_TRIANGLES, s.indexCount(), GL.GL_UNSIGNED_INT,
						(long) s.firstIndex() * Integer.BYTES, s.baseVertex());
			}
		}

		final List<GPULayer.UploadedInstances> instances = slice.instances();
		if (!instances.isEmpty()) {
			ensureSceneInstancedProgram(gl, ctx.shaders(), state);
			ensureDummyShadowTex(gl, state);
			state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());
			state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, dummyShadowTex);
			state.bindProgram(sceneInstancedProgram.id());
			sceneInstancedProgram.setInt(gl, "uPremultiplyTex", 0);
			for (int i = 0; i < instances.size(); i++) {
				final GPULayer.UploadedInstances inst = instances.get(i);
				if (inst.instanceCount() <= 0 || inst.instanceVbo() == 0) continue;
				final MeshLibrary.GPUMesh gpuMesh = inst.meshAssetId() > 0
						? ctx.meshes().getAsset(inst.meshAssetId())
						: ctx.meshes().getBuiltIn(inst.builtInMeshId());
				if (gpuMesh == null || gpuMesh.parts() == null) continue;
				for (final MeshLibrary.MeshPart part : gpuMesh.parts()) {
					if (part == null || part.slice() == null || part.slice().indexCount() <= 0) continue;
					final GPUMemoryArena.ArenaSlice s = part.slice();
					final int texId = part.alternateTexture() && inst.altTextureAssetId() > 0
							? inst.altTextureAssetId()
							: inst.textureAssetId() > 0 ? inst.textureAssetId() : part.materialTextureAssetId();
					final TextureAtlasManager.TextureHandle tex = texId > 0 ? textures.get(texId) : null;
					final boolean useAtlas = tex != null && tex.isAtlas();
					sceneInstancedProgram.setInt(gl, "uForceTextured", texId > 0 ? 1 : 0);
					bindSceneTexture(gl, state, sceneInstancedProgram, textures, tex, useAtlas, inst.usesAtlasUv());
					final InstancedSlabVao entry = acquireInstancedVao(gl, state, ctx.arena(), s.slabIndex(),
							inst.instanceVbo(), inst.byteOffset());
					state.bindVao(entry.vao);
					gl.glDrawElementsInstancedBaseVertex(GL.GL_TRIANGLES, s.indexCount(), GL.GL_UNSIGNED_INT,
							(long) s.firstIndex() * Integer.BYTES, inst.instanceCount(), s.baseVertex());
				}
			}
		}

		final List<GPULayer.UploadedPolylines> polylines = slice.polylines();
		if (!polylines.isEmpty()) {
			if (polyProgram == null) {
				polyProgram = ctx.shaders().getOrLoad(gl, "polyline", "polyline.vert", "polyline.frag");
			}
			if (polyVao == 0) {
				gl.glGenVertexArrays(1, singleId, 0);
				polyVao = singleId[0];
			}
			state.bindProgram(polyProgram.id());
			state.bindVao(polyVao);
			for (int i = 0; i < polylines.size(); i++) {
				final GPULayer.UploadedPolylines batch = polylines.get(i);
				if (batch.segmentCount() <= 0 || batch.segmentVbo() == 0) continue;
				VertexLayouts.configurePolylineVao(gl, batch.segmentVbo());
				gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.segmentCount());
			}
		}

		final List<GPULayer.UploadedSdf2D> sdfs = slice.sdf2Ds();
		if (!sdfs.isEmpty()) {
			if (sdfProgram == null) {
				sdfProgram = ctx.shaders().getOrLoad(gl, "sdf2d", "sdf2d.vert", "sdf2d.frag");
				state.bindProgram(sdfProgram.id());
				sdfProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
			}
			ensureDummyShadowTex(gl, state);
			state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, dummyShadowTex);
			if (sdfVao == 0) {
				gl.glGenVertexArrays(1, singleId, 0);
				sdfVao = singleId[0];
			}
			state.bindProgram(sdfProgram.id());
			state.bindVao(sdfVao);
			for (int i = 0; i < sdfs.size(); i++) {
				final GPULayer.UploadedSdf2D batch = sdfs.get(i);
				if (batch.quadCount() <= 0 || batch.quadVbo() == 0) continue;
				VertexLayouts.configureSdf2DVao(gl, batch.quadVbo());
				gl.glDrawArraysInstanced(GL.GL_TRIANGLES, 0, QUAD_VERTEX_COUNT, batch.quadCount());
			}
		}
	}

	private void drawCornerResizeAnchors(final GL4RenderGraph.RenderContext ctx, final float x, final float y,
			final float w, final float h, final int activeCorner, final float alpha) {
		final int haloRgba = applyAlpha(ANCHOR_HALO_RGBA, alpha);
		final float inset = 2f;
		final float baseArm = Math.min(13f, Math.max(6f, Math.min(w, h) * 0.2f));
		for (int c = 0; c < 4; c++) {
			final boolean active = c == activeCorner;
			final float arm = baseArm + (active ? 2f : 0f);
			final float thick = active ? 3.2f : 2.4f;
			final boolean left = c == 0 || c == 3;
			final boolean top = c == 0 || c == 1;
			final float hx = left ? (x + inset) : (x + w - inset - arm);
			final float hy = top ? (y + inset) : (y + h - inset - thick);
			final float vx = left ? (x + inset) : (x + w - inset - thick);
			final float vy = top ? (y + inset) : (y + h - inset - arm);
			final int fgRgba = applyAlpha(active ? ANCHOR_ACTIVE_RGBA : ANCHOR_IDLE_RGBA, alpha);

			// Contrast halo backing so the L-brackets remain legible on both bright charts and dark 3D feeds.
			drawRoundedPanel(ctx, hx - 1f, hy - 1f, arm + 2f, thick + 2f, haloRgba, 0, 1.6f, 0f);
			drawRoundedPanel(ctx, vx - 1f, vy - 1f, thick + 2f, arm + 2f, haloRgba, 0, 1.6f, 0f);

			drawRoundedPanel(ctx, hx, hy, arm, thick, fgRgba, 0, 1.2f, 0f);
			drawRoundedPanel(ctx, vx, vy, thick, arm, fgRgba, 0, 1.2f, 0f);
		}
	}

	private void drawKeystoneMarks(final GL4RenderGraph.RenderContext ctx, final int logicalW, final int logicalH,
			final float dpiScale) {
		final float[] corners = ctx.keystoneCorners8();
		final int selected = ctx.keystoneSelectedCorner();
		final int hovered = ctx.keystoneHoveredCorner();
		final float pillH = 28f;

		for (int i = 0; i < 4; i++) {
			final double cx = Math.round(corners[i * 2] * 1000.0) / 1000.0;
			final double cy = Math.round(corners[i * 2 + 1] * 1000.0) / 1000.0;
			final String label = cx + "," + cy;
			final float pillW = Math.max(64f, label.length() * 8f + 16f);

			final float pillX = (i == 0 || i == 1) ? 0f : Math.max(0f, logicalW - pillW);
			final float pillY = (i == 1 || i == 2) ? 0f : Math.max(0f, logicalH - pillH);
			final int bg = i == selected ? KS_SELECTED_RGBA : i == hovered ? KS_HOVERED_RGBA : KS_IDLE_RGBA;

			drawRoundedPanel(ctx, pillX, pillY, pillW, pillH, bg, WHITE_RGBA, 4f, dpiScale);
			if (textPass != null) {
				textPass.renderHudText(ctx, label, pillX + 8f, pillY + 7f, WHITE_RGBA, 12f);
			}
		}
	}

	// -------------------------------------------------------------------------
	// Internal helpers
	// -------------------------------------------------------------------------

	private void uploadScreenFrameUbo(final GL4RenderGraph.RenderContext ctx, final FrameDescriptor frame,
			final int logicalW, final int logicalH, final float dpiScale) {
		if (cachedWorldFrameRef != frame) {
			cachedWorldFrameRef = frame;
			cachedScreenFrame = new FrameDescriptor(frame.bgRgba(), 1f, 1f, 1f, frame.worldWidth(),
					frame.worldHeight(), frame.maxEnvDim(), false, false, true, true, frame.antialias(), false, false,
					0f, false, null, null, false, null, false, 0f, 0f, 0f, 0f, 0f, false, 0f, 0f, 0f, 0f);
		}
		ctx.uniformBuffers().uploadFrame(ctx.gl(), identityMat4, screenOrtho, screenOrtho, invScreenOrtho, null,
				cachedScreenFrame, ctx.physW(), ctx.physH(), logicalW, logicalH, dpiScale, ctx.timeSeconds(), 0.1f,
				false);
	}

	private void ensureSceneMergedProgram(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (sceneMergedProgram != null) return;
		sceneMergedProgram = shaders.getOrLoad(gl, "scene_merged", "scene.vert", "scene.frag");
		state.bindProgram(sceneMergedProgram.id());
		sceneMergedProgram.setInt(gl, "uTexture", TEX_UNIT_DIFFUSE);
		sceneMergedProgram.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		sceneMergedProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
	}

	private void ensureSceneInstancedProgram(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (sceneInstancedProgram != null) return;
		sceneInstancedProgram = shaders.getOrLoad(gl, "scene_instanced", "scene.vert", "scene.frag", "INSTANCED");
		state.bindProgram(sceneInstancedProgram.id());
		sceneInstancedProgram.setInt(gl, "uTexture", TEX_UNIT_DIFFUSE);
		sceneInstancedProgram.setInt(gl, "uAtlasTexture", TEX_UNIT_ATLAS);
		sceneInstancedProgram.setInt(gl, "uShadowMaps", TEX_UNIT_SHADOW);
	}

	private void ensureDummyShadowTex(final GL4 gl, final GL4StateTracker state) {
		if (dummyShadowTex != 0) return;
		gl.glGenTextures(1, singleId, 0);
		dummyShadowTex = singleId[0];
		state.bindTexture(TEX_UNIT_SHADOW, GL2ES3.GL_TEXTURE_2D_ARRAY, dummyShadowTex);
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
	}

	private InstancedSlabVao acquireInstancedVao(final GL4 gl, final GL4StateTracker state, final GPUMemoryArena arena,
			final int slabIndex, final int instanceVbo, final long byteOffset) {
		InstancedSlabVao entry = instancedVaos.get(slabIndex);
		if (entry == null) {
			gl.glGenVertexArrays(1, singleId, 0);
			entry = new InstancedSlabVao(singleId[0]);
			instancedVaos.put(slabIndex, entry);
		}
		state.bindVao(entry.vao);
		final long gen = arena.getSlabGeneration(slabIndex);
		if (entry.slabGeneration != gen) {
			VertexLayouts.configureMeshVao(gl, arena.getVertexVbo(slabIndex), arena.getIndexVbo(slabIndex), 0);
			entry.slabGeneration = gen;
		}
		VertexLayouts.configureInstanceAttributes(gl, instanceVbo, byteOffset);
		return entry;
	}

	private void updateFps(final float timeSeconds) {
		if (lastTimeSeconds >= 0f) {
			final float dt = timeSeconds - lastTimeSeconds;
			if (dt > 1e-4f && dt < 2.0f) {
				final float instant = 1f / dt;
				smoothedFps = smoothedFps <= 0f ? instant : smoothedFps * 0.9f + instant * 0.1f;
				final int rounded = Math.round(smoothedFps);
				if (rounded != lastDisplayedFps) {
					lastDisplayedFps = rounded;
					cachedFpsText = "FPS: " + rounded;
				}
			}
		}
		lastTimeSeconds = timeSeconds;
	}

	private static void bindOverlayDefaultTextures(final GL4StateTracker state, final TextureAtlasManager textures) {
		state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, textures.getNeutralTextureId());
		state.bindTexture(TEX_UNIT_ATLAS, GL2ES3.GL_TEXTURE_2D_ARRAY, textures.getAtlasTextureArrayId());
	}

	private static void bindSceneTexture(final GL4 gl, final GL4StateTracker state,
			final ShaderLibrary.Program program, final TextureAtlasManager textures,
			final TextureAtlasManager.TextureHandle tex, final boolean useAtlas, final boolean instanceHasAtlasUv) {
		if (useAtlas) {
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D, textures.getNeutralTextureId());
			program.setInt(gl, "uUseAtlas", 1);
			program.setFloat(gl, "uAtlasLayer", tex.atlasLayer());
			program.setVec4(gl, "uAtlasUvRect", tex.u0(), tex.v0(), tex.uScale(), tex.vScale());
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", instanceHasAtlasUv ? 0 : 1);
			}
		} else {
			state.bindTexture(TEX_UNIT_DIFFUSE, GL.GL_TEXTURE_2D,
					tex != null ? tex.glTextureId() : textures.getNeutralTextureId());
			program.setInt(gl, "uUseAtlas", 0);
			program.setFloat(gl, "uAtlasLayer", 0f);
			program.setVec4(gl, "uAtlasUvRect", 0f, 0f, 1f, 1f);
			if (program.uniform(gl, "uApplyAtlasUvRect") >= 0) {
				program.setInt(gl, "uApplyAtlasUvRect", 0);
			}
		}
	}

	private static int applyAlpha(final int rgba, final float alphaMult) {
		final int a = Math.clamp(Math.round(((rgba >>> 24) & 0xFF) * alphaMult), 0, 255);
		return (rgba & 0x00FFFFFF) | (a << 24);
	}

	private static void setColorUniform(final GL4 gl, final ShaderLibrary.Program program, final String name,
			final int rgba) {
		program.setVec4(gl, name, (rgba & 0xFF) / 255f, ((rgba >>> 8) & 0xFF) / 255f, ((rgba >>> 16) & 0xFF) / 255f,
				((rgba >>> 24) & 0xFF) / 255f);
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

	private void deleteVao(final GL4 gl, final int vao) {
		if (vao != 0) {
			singleId[0] = vao;
			gl.glDeleteVertexArrays(1, singleId, 0);
		}
	}
}
