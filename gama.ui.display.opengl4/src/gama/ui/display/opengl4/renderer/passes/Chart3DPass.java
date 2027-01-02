/*******************************************************************************************************
 *
 * Chart3DPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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
import java.nio.IntBuffer;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.gpu.ShaderLibrary;
import gama.ui.display.opengl4.protocol.Chart3DScene;
import gama.ui.display.opengl4.protocol.Chart3DViewState;
import gama.ui.display.opengl4.protocol.LayerDescriptor;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;

/**
 * Renders interactive Jzy3d-style 3D charts inside each chart layer's dedicated depth-tested sub-viewport, including
 * dynamic back-wall {@code AxeBox} walls and gridlines, two-point lit 3D geometry, optional wireframe overlay,
 * projected silhouette axis ticks/titles, a live corner XYZ orientation triad, and a hover micro-toolbar.
 */
public final class Chart3DPass {

	/** Hover micro-toolbar button IDs (shared with {@code GL4Chart3DController}). */
	public static final int BTN_ISO = 0;
	public static final int BTN_TOP = 1;
	public static final int BTN_FRONT = 2;
	public static final int BTN_SIDE = 3;
	public static final int BTN_ORTHO = 4;
	public static final int BTN_WIRE = 5;
	public static final int BTN_RESET = 6;

	public static final String[] TOOLBAR_LABELS = { "Iso", "Top", "Front", "Side", "Ortho", "Wire", "Reset" };
	private static final float[] TOOLBAR_WIDTHS = { 28f, 30f, 38f, 32f, 40f, 34f, 38f };
	private static final float TOOLBAR_H = 19f;
	private static final float TOOLBAR_GAP = 4f;
	private static final float TOOLBAR_PAD = 6f;

	private static final int TRIAD_X_RGBA = (255 << 24) | (82 << 16) | (82 << 8) | 224;
	private static final int TRIAD_Y_RGBA = (255 << 24) | (92 << 16) | (165 << 8) | 59;
	private static final int TRIAD_Z_RGBA = (255 << 24) | (246 << 16) | (130 << 8) | 59;

	private final TextPass textPass;
	private final int[] singleId = new int[1];

	private ShaderLibrary.Program program;
	private int solidVao;
	private int solidVbo;
	private int solidEbo;
	private int lineVao;
	private int lineVbo;
	private boolean initialized;

	private ByteBuffer solidScratch = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.nativeOrder());
	private IntBuffer indexScratch = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.nativeOrder()).asIntBuffer();
	private ByteBuffer lineScratch = ByteBuffer.allocateDirect(32 * 1024).order(ByteOrder.nativeOrder());
	private ByteBuffer wallScratch = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder());
	private ByteBuffer boxLineScratch = ByteBuffer.allocateDirect(16 * 1024).order(ByteOrder.nativeOrder());

	private final Matrix4f viewMat = new Matrix4f();
	private final Matrix4f projMat = new Matrix4f();
	private final Matrix4f mvpMat = new Matrix4f();
	private final Matrix4f ortho2D = new Matrix4f();
	private final Vector3f eyePos = new Vector3f();
	private final Vector4f projTmp = new Vector4f();

	public Chart3DPass(final TextPass textPass) {
		this.textPass = textPass;
	}

	/**
	 * Computes view, projection, MVP, and eye position for a 3D chart sub-viewport. Shared between GPU rendering and
	 * CPU 3D hover picking so screen projections match 1:1.
	 */
	public static void buildMatrices(final Chart3DViewState vs, final float plotW, final float plotH,
			final Matrix4f outView, final Matrix4f outProj, final Matrix4f outMvp, final Vector3f outEye) {
		final float az = (float) Math.toRadians(vs.azimuthDeg());
		final float el = (float) Math.toRadians(Math.clamp(vs.elevationDeg(), -88f, 88f));
		final float dist = Math.clamp(vs.distance(), 1.15f, 6.5f);
		final float cosEl = (float) Math.cos(el);
		final float ex = dist * cosEl * (float) Math.sin(az);
		final float ey = -dist * cosEl * (float) Math.cos(az);
		final float ez = dist * (float) Math.sin(el);
		outEye.set(ex, ey, ez);

		outView.setLookAt(ex, ey, ez, 0f, 0f, 0f, 0f, 0f, 1f);
		outView.translateLocal(vs.panX(), vs.panY(), 0f);

		final float aspect = Math.max(0.15f, plotW / Math.max(1f, plotH));
		if (vs.ortho()) {
			final float halfH = dist * 0.34f;
			final float halfW = halfH * aspect;
			outProj.setOrtho(-halfW, halfW, -halfH, halfH, 0.1f, 30f);
		} else {
			outProj.setPerspective((float) Math.toRadians(36.0), aspect, 0.1f, 30f);
		}
		outProj.mul(outView, outMvp);
	}

	/**
	 * Hit-tests the hover micro-toolbar pills in top-down logical window coordinates, returning a {@code BTN_*} index or
	 * {@code -1} if outside all pills.
	 */
	public static int hitTestToolbar(final float plotScreenX, final float plotScreenY, final float plotW,
			final float plotH, final float mouseX, final float mouseY, final boolean showWireButton) {
		if (plotW < 120f || plotH < 60f) return -1;
		final float barY = plotScreenY + TOOLBAR_PAD;
		if (mouseY < barY || mouseY > barY + TOOLBAR_H) return -1;

		float totalW = 0f;
		for (int i = 0; i < TOOLBAR_LABELS.length; i++) {
			if (i == BTN_WIRE && !showWireButton) continue;
			if (totalW > 0f) totalW += TOOLBAR_GAP;
			totalW += TOOLBAR_WIDTHS[i];
		}
		if (totalW + 2f * TOOLBAR_PAD > plotW) return -1;

		float x = plotScreenX + plotW - TOOLBAR_PAD - totalW;
		for (int i = 0; i < TOOLBAR_LABELS.length; i++) {
			if (i == BTN_WIRE && !showWireButton) continue;
			final float w = TOOLBAR_WIDTHS[i];
			if (mouseX >= x && mouseX <= x + w) return i;
			x += w + TOOLBAR_GAP;
		}
		return -1;
	}

	private void initialize(final GL4 gl, final ShaderLibrary shaders, final GL4StateTracker state) {
		if (initialized) return;
		program = shaders.getOrLoad(gl, "chart3d", "chart3d.vert", "chart3d.frag");

		gl.glGenVertexArrays(1, singleId, 0);
		solidVao = singleId[0];
		gl.glGenBuffers(1, singleId, 0);
		solidVbo = singleId[0];
		gl.glGenBuffers(1, singleId, 0);
		solidEbo = singleId[0];

		state.bindVao(solidVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, solidVbo);
		gl.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, solidEbo);
		gl.glEnableVertexAttribArray(0);
		gl.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, Chart3DScene.SOLID_VERTEX_STRIDE, 0L);
		gl.glEnableVertexAttribArray(1);
		gl.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, Chart3DScene.SOLID_VERTEX_STRIDE, 12L);
		gl.glEnableVertexAttribArray(2);
		gl.glVertexAttribPointer(2, 4, GL.GL_UNSIGNED_BYTE, true, Chart3DScene.SOLID_VERTEX_STRIDE, 24L);

		gl.glGenVertexArrays(1, singleId, 0);
		lineVao = singleId[0];
		gl.glGenBuffers(1, singleId, 0);
		lineVbo = singleId[0];

		state.bindVao(lineVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, lineVbo);
		gl.glEnableVertexAttribArray(0);
		gl.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, Chart3DScene.LINE_VERTEX_STRIDE, 0L);
		gl.glDisableVertexAttribArray(1);
		gl.glVertexAttrib3f(1, 0f, 0f, 1f);
		gl.glEnableVertexAttribArray(2);
		gl.glVertexAttribPointer(2, 4, GL.GL_UNSIGNED_BYTE, true, Chart3DScene.LINE_VERTEX_STRIDE, 12L);

		state.bindVao(0);
		initialized = true;
	}

	/**
	 * Renders a single 3D chart scene inside {@code (desc.screenX() + scene.plotX(), desc.screenY() + scene.plotY())}.
	 */
	public void render(final GL4RenderGraph.RenderContext ctx, final LayerDescriptor desc, final Chart3DScene scene,
			final OverlayPass overlayPass) {
		if (ctx == null || desc == null || scene == null || scene.isEmpty()) return;
		if (scene.plotW() < 16f || scene.plotH() < 16f) return;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		if (!initialized) {
			initialize(gl, ctx.shaders(), state);
		}

		final Chart3DViewState vs = ctx.getChart3DView(desc.layerId(), scene.isPie());
		final float dpi = Math.max(1f, ctx.dpiScale());
		final float plotScreenX = desc.screenX() + scene.plotX();
		final float plotScreenY = desc.screenY() + scene.plotY();
		final float plotW = scene.plotW();
		final float plotH = scene.plotH();

		final int vpX = Math.max(0, Math.round(plotScreenX * dpi));
		final int vpW = Math.max(1, Math.round(plotW * dpi));
		final int vpH = Math.max(1, Math.round(plotH * dpi));
		final int vpY = Math.max(0, ctx.physH() - Math.round((plotScreenY + plotH) * dpi));

		buildMatrices(vs, plotW, plotH, viewMat, projMat, mvpMat, eyePos);

		// 1. Sub-viewport 3D depth-tested pass
		state.setViewport(vpX, vpY, vpW, vpH);
		state.setScissor(true, vpX, vpY, vpW, vpH);
		state.setDepth(true, true, GL.GL_LESS);
		gl.glClear(GL.GL_DEPTH_BUFFER_BIT);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setPolygonMode(GL2GL3.GL_FILL);

		state.bindProgram(program.id());
		program.setMat4(gl, "uMvp", mvpMat);
		program.setVec3(gl, "uEyePos", eyePos.x, eyePos.y, eyePos.z);
		program.setVec4(gl, "uOverrideColor", 0f, 0f, 0f, 0f);

		final float backX = eyePos.x >= 0f ? -0.5f : 0.5f;
		final float backY = eyePos.y >= 0f ? -0.5f : 0.5f;
		final float backZ = eyePos.z >= 0f ? -0.5f : 0.5f;

		if (scene.showBox()) {
			drawAxeBoxBackWalls(gl, state, scene, backX, backY, backZ);
		}

		if (scene.solidIndexCount() > 0 && scene.solidVertCount() > 0 && scene.solidVerts28B() != null
				&& scene.solidIndices() != null) {
			drawSolidMesh(gl, state, scene, vs.wireframe());
		}

		if (scene.lineVertCount() >= 2 && scene.lineVerts16B() != null) {
			drawLineBatch(gl, state, scene.lineVerts16B(), scene.lineVertCount(), Math.max(1f, dpi * 1.25f));
		}

		// 2. Restore full viewport & draw projected silhouette axis labels, corner triad, and hover micro-toolbar
		state.disableScissor();
		state.setViewport(0, 0, ctx.physW(), ctx.physH());
		state.setDepth(false, false, GL.GL_LEQUAL);

		if (scene.showBox()) {
			drawProjectedAxisLabels(ctx, scene, plotScreenX, plotScreenY, plotW, plotH, backX, backY, backZ);
		}
		if (plotW >= 90f && plotH >= 80f) {
			drawOrientationTriad(ctx, gl, state, plotScreenX, plotScreenY, plotW, plotH, scene.textRgba());
		}
		if (vs.hovered() && overlayPass != null) {
			drawHoverToolbar(ctx, overlayPass, plotScreenX, plotScreenY, plotW, plotH, vs, !scene.isPie(),
					scene.bgRgba());
		}

		// Restore OverlayPass default state
		state.setDepth(false, false, GL.GL_LEQUAL);
		state.setCull(false, GL.GL_BACK, GL.GL_CCW);
		state.setPolygonMode(GL2GL3.GL_FILL);
		state.setBlend(true, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
	}

	private void drawAxeBoxBackWalls(final GL4 gl, final GL4StateTracker state, final Chart3DScene scene,
			final float backX, final float backY, final float backZ) {
		final boolean dark = isDark(scene.bgRgba());
		final int wallRgba = dark ? packRgba(255, 255, 255, 14) : packRgba(15, 23, 42, 11);
		final int floorRgba = dark ? packRgba(255, 255, 255, 20) : packRgba(15, 23, 42, 17);

		// 3 back-facing quads = 18 solid vertices (unlit)
		wallScratch.clear();
		// Floor/ceiling wall at z = backZ
		putSolidQuad(wallScratch, -0.5f, -0.5f, backZ, 0.5f, -0.5f, backZ, 0.5f, 0.5f, backZ, -0.5f, 0.5f, backZ,
				floorRgba);
		// X back wall at x = backX
		putSolidQuad(wallScratch, backX, -0.5f, -0.5f, backX, 0.5f, -0.5f, backX, 0.5f, 0.5f, backX, -0.5f, 0.5f,
				wallRgba);
		// Y back wall at y = backY
		putSolidQuad(wallScratch, -0.5f, backY, -0.5f, 0.5f, backY, -0.5f, 0.5f, backY, 0.5f, -0.5f, backY, 0.5f,
				wallRgba);
		wallScratch.flip();

		program.setInt(gl, "uLit", 0);
		state.setDepth(true, false, GL.GL_LESS);
		state.bindVao(solidVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, solidVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, wallScratch.remaining(), wallScratch, GL2ES2.GL_STREAM_DRAW);
		gl.glDrawArrays(GL.GL_TRIANGLES, 0, 18);
		state.setDepth(true, true, GL.GL_LESS);

		// Back-wall gridlines + outer cube frame
		boxLineScratch.clear();
		int lineVerts = 0;
		final int gridRgba = scene.gridRgba();
		final int axisRgba = scene.axisRgba();

		if (scene.showGrid()) {
			if (scene.xTickPos() != null) {
				for (final float u : scene.xTickPos()) {
					final float x = u - 0.5f;
					lineVerts = putLine(x, -0.5f, backZ, x, 0.5f, backZ, gridRgba, lineVerts);
					lineVerts = putLine(x, backY, -0.5f, x, backY, 0.5f, gridRgba, lineVerts);
				}
			}
			if (scene.yTickPos() != null) {
				for (final float u : scene.yTickPos()) {
					final float y = u - 0.5f;
					lineVerts = putLine(-0.5f, y, backZ, 0.5f, y, backZ, gridRgba, lineVerts);
					lineVerts = putLine(backX, y, -0.5f, backX, y, 0.5f, gridRgba, lineVerts);
				}
			}
			if (scene.zTickPos() != null) {
				for (final float u : scene.zTickPos()) {
					final float z = u - 0.5f;
					lineVerts = putLine(-0.5f, backY, z, 0.5f, backY, z, gridRgba, lineVerts);
					lineVerts = putLine(backX, -0.5f, z, backX, 0.5f, z, gridRgba, lineVerts);
				}
			}
		}

		// 9 edges bordering the 3 back walls
		final float frontX = -backX;
		final float frontY = -backY;
		final float frontZ = -backZ;
		lineVerts = putLine(-0.5f, backY, backZ, 0.5f, backY, backZ, axisRgba, lineVerts);
		lineVerts = putLine(-0.5f, frontY, backZ, 0.5f, frontY, backZ, axisRgba, lineVerts);
		lineVerts = putLine(backX, -0.5f, backZ, backX, 0.5f, backZ, axisRgba, lineVerts);
		lineVerts = putLine(frontX, -0.5f, backZ, frontX, 0.5f, backZ, axisRgba, lineVerts);
		lineVerts = putLine(backX, backY, -0.5f, backX, backY, 0.5f, axisRgba, lineVerts);
		lineVerts = putLine(frontX, backY, -0.5f, frontX, backY, 0.5f, axisRgba, lineVerts);
		lineVerts = putLine(backX, frontY, -0.5f, backX, frontY, 0.5f, axisRgba, lineVerts);
		lineVerts = putLine(-0.5f, backY, frontZ, 0.5f, backY, frontZ, axisRgba, lineVerts);
		lineVerts = putLine(backX, -0.5f, frontZ, backX, 0.5f, frontZ, axisRgba, lineVerts);

		boxLineScratch.flip();
		state.bindVao(lineVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, lineVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, boxLineScratch.remaining(), boxLineScratch, GL2ES2.GL_STREAM_DRAW);
		gl.glLineWidth(1.0f);
		gl.glDrawArrays(GL.GL_LINES, 0, lineVerts);
	}

	private void drawSolidMesh(final GL4 gl, final GL4StateTracker state, final Chart3DScene scene,
			final boolean wireframeOverlay) {
		final int vBytes = scene.solidVertCount() * Chart3DScene.SOLID_VERTEX_STRIDE;
		if (solidScratch.capacity() < vBytes) {
			solidScratch = ByteBuffer.allocateDirect(Math.max(vBytes, solidScratch.capacity() * 2))
					.order(ByteOrder.nativeOrder());
		}
		solidScratch.clear();
		solidScratch.put(scene.solidVerts28B(), 0, vBytes).flip();

		final int iCount = scene.solidIndexCount();
		if (indexScratch.capacity() < iCount) {
			indexScratch = ByteBuffer.allocateDirect(Math.max(iCount * 4, indexScratch.capacity() * 8))
					.order(ByteOrder.nativeOrder()).asIntBuffer();
		}
		indexScratch.clear();
		indexScratch.put(scene.solidIndices(), 0, iCount).flip();

		state.bindVao(solidVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, solidVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, vBytes, solidScratch, GL2ES2.GL_STREAM_DRAW);
		gl.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, solidEbo);
		gl.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, (long) iCount * Integer.BYTES, indexScratch, GL2ES2.GL_STREAM_DRAW);

		program.setInt(gl, "uLit", 1);
		program.setVec4(gl, "uOverrideColor", 0f, 0f, 0f, 0f);
		gl.glDrawElements(GL.GL_TRIANGLES, iCount, GL.GL_UNSIGNED_INT, 0L);

		if (wireframeOverlay) {
			gl.glEnable(GL2GL3.GL_POLYGON_OFFSET_LINE);
			gl.glPolygonOffset(-1.0f, -1.0f);
			state.setPolygonMode(GL2GL3.GL_LINE);
			program.setInt(gl, "uLit", 0);
			program.setVec4(gl, "uOverrideColor", 0.08f, 0.10f, 0.14f, 0.45f);
			gl.glDrawElements(GL.GL_TRIANGLES, iCount, GL.GL_UNSIGNED_INT, 0L);
			state.setPolygonMode(GL2GL3.GL_FILL);
			gl.glDisable(GL2GL3.GL_POLYGON_OFFSET_LINE);
			program.setVec4(gl, "uOverrideColor", 0f, 0f, 0f, 0f);
		}
	}

	private void drawLineBatch(final GL4 gl, final GL4StateTracker state, final byte[] bytes, final int vertCount,
			final float lineWidth) {
		final int byteLen = vertCount * Chart3DScene.LINE_VERTEX_STRIDE;
		if (lineScratch.capacity() < byteLen) {
			lineScratch = ByteBuffer.allocateDirect(Math.max(byteLen, lineScratch.capacity() * 2))
					.order(ByteOrder.nativeOrder());
		}
		lineScratch.clear();
		lineScratch.put(bytes, 0, byteLen).flip();

		program.setInt(gl, "uLit", 0);
		program.setVec4(gl, "uOverrideColor", 0f, 0f, 0f, 0f);
		state.bindVao(lineVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, lineVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, byteLen, lineScratch, GL2ES2.GL_STREAM_DRAW);
		gl.glLineWidth(Math.clamp(lineWidth, 1f, 4f));
		gl.glDrawArrays(GL.GL_LINES, 0, vertCount);
	}

	private void drawProjectedAxisLabels(final GL4RenderGraph.RenderContext ctx, final Chart3DScene scene,
			final float plotX, final float plotY, final float plotW, final float plotH, final float backX,
			final float backY, final float backZ) {
		if (textPass == null) return;
		final float frontX = -backX;
		final float frontY = -backY;
		final int textRgba = scene.textRgba();

		// X ticks along front-bottom X edge (y = frontY, z = backZ)
		drawEdgeTicks(ctx, scene.xTickPos(), scene.xTickLabels(), 0, frontY, backZ, 0f, frontY > 0 ? 0.08f : -0.08f,
				backZ > 0 ? 0.04f : -0.04f, plotX, plotY, plotW, plotH, textRgba);
		if (scene.xTitle() != null && !scene.xTitle().isEmpty()) {
			drawProjectedText(ctx, scene.xTitle(), 0f, frontY + (frontY > 0 ? 0.20f : -0.20f),
					backZ + (backZ > 0 ? 0.08f : -0.08f), plotX, plotY, plotW, plotH, textRgba, 11f);
		}

		// Y ticks along front-bottom Y edge (x = frontX, z = backZ)
		drawEdgeTicks(ctx, scene.yTickPos(), scene.yTickLabels(), 1, frontX, backZ, frontX > 0 ? 0.08f : -0.08f, 0f,
				backZ > 0 ? 0.04f : -0.04f, plotX, plotY, plotW, plotH, textRgba);
		if (scene.yTitle() != null && !scene.yTitle().isEmpty()) {
			drawProjectedText(ctx, scene.yTitle(), frontX + (frontX > 0 ? 0.20f : -0.20f), 0f,
					backZ + (backZ > 0 ? 0.08f : -0.08f), plotX, plotY, plotW, plotH, textRgba, 11f);
		}

		// Z ticks along leftmost outer vertical edge among (backX, frontY) and (frontX, backY)
		final float sxA = projectScreenX(backX, frontY, 0f, plotX, plotW);
		final float sxB = projectScreenX(frontX, backY, 0f, plotX, plotW);
		final float zx = sxA <= sxB ? backX : frontX;
		final float zy = sxA <= sxB ? frontY : backY;
		drawEdgeTicks(ctx, scene.zTickPos(), scene.zTickLabels(), 2, zx, zy, zx > 0 ? 0.07f : -0.07f,
				zy > 0 ? 0.07f : -0.07f, 0f, plotX, plotY, plotW, plotH, textRgba);
		if (scene.zTitle() != null && !scene.zTitle().isEmpty()) {
			drawProjectedText(ctx, scene.zTitle(), zx + (zx > 0 ? 0.16f : -0.16f), zy + (zy > 0 ? 0.16f : -0.16f), 0f,
					plotX, plotY, plotW, plotH, textRgba, 11f);
		}
	}

	private void drawEdgeTicks(final GL4RenderGraph.RenderContext ctx, final float[] pos, final String[] labels,
			final int axis, final float fixedA, final float fixedB, final float ox, final float oy, final float oz,
			final float plotX, final float plotY, final float plotW, final float plotH, final int textRgba) {
		if (pos == null || labels == null) return;
		final int n = Math.min(pos.length, labels.length);
		float prevSx = -9999f, prevSy = -9999f;
		for (int i = 0; i < n; i++) {
			final String lbl = labels[i];
			if (lbl == null || lbl.isEmpty()) continue;
			final float u = pos[i] - 0.5f;
			final float wx = axis == 0 ? u : fixedA;
			final float wy = axis == 1 ? u : (axis == 0 ? fixedA : fixedB);
			final float wz = axis == 2 ? u : fixedB;
			if (!projectToScreen(wx + ox, wy + oy, wz + oz, plotX, plotY, plotW, plotH)) continue;
			final float sx = projTmp.x;
			final float sy = projTmp.y;
			final float dx = sx - prevSx;
			final float dy = sy - prevSy;
			if (dx * dx + dy * dy < 320f) continue; // Keep at least ~18px between adjacent projected labels
			prevSx = sx;
			prevSy = sy;
			textPass.renderHudText(ctx, lbl, sx - lbl.length() * 2.8f, sy - 5f, textRgba, 9.5f);
		}
	}

	private void drawProjectedText(final GL4RenderGraph.RenderContext ctx, final String text, final float wx,
			final float wy, final float wz, final float plotX, final float plotY, final float plotW, final float plotH,
			final int textRgba, final float sizePt) {
		if (!projectToScreen(wx, wy, wz, plotX, plotY, plotW, plotH)) return;
		textPass.renderHudText(ctx, text, projTmp.x - text.length() * 3.1f, projTmp.y - 6f, textRgba, sizePt);
	}

	private float projectScreenX(final float wx, final float wy, final float wz, final float plotX, final float plotW) {
		projTmp.set(wx, wy, wz, 1f).mul(mvpMat);
		if (Math.abs(projTmp.w) < 1e-6f) return plotX + plotW * 0.5f;
		return plotX + (projTmp.x / projTmp.w * 0.5f + 0.5f) * plotW;
	}

	private boolean projectToScreen(final float wx, final float wy, final float wz, final float plotX,
			final float plotY, final float plotW, final float plotH) {
		projTmp.set(wx, wy, wz, 1f).mul(mvpMat);
		if (Math.abs(projTmp.w) < 1e-6f || projTmp.w <= 0f) return false;
		final float ndcX = projTmp.x / projTmp.w;
		final float ndcY = projTmp.y / projTmp.w;
		if (ndcX < -1.15f || ndcX > 1.15f || ndcY < -1.15f || ndcY > 1.15f) return false;
		projTmp.x = plotX + (ndcX * 0.5f + 0.5f) * plotW;
		projTmp.y = plotY + (0.5f - ndcY * 0.5f) * plotH;
		return true;
	}

	private void drawOrientationTriad(final GL4RenderGraph.RenderContext ctx, final GL4 gl, final GL4StateTracker state,
			final float plotX, final float plotY, final float plotW, final float plotH, final int textRgba) {
		final float cx = plotX + 24f;
		final float cy = plotY + plotH - 24f;
		final float arm = 15f;

		// Transform unit X/Y/Z directions by the rotation component of viewMat (screen +Y is down, so negate vy).
		final float xx = cx + viewMat.m00() * arm, xy = cy - viewMat.m01() * arm;
		final float yx = cx + viewMat.m10() * arm, yy = cy - viewMat.m11() * arm;
		final float zx = cx + viewMat.m20() * arm, zy = cy - viewMat.m21() * arm;

		ortho2D.setOrtho(0f, Math.max(1, ctx.logicalW()), Math.max(1, ctx.logicalH()), 0f, -1f, 1f);
		boxLineScratch.clear();
		int n = 0;
		n = putLine(cx, cy, 0f, xx, xy, 0f, TRIAD_X_RGBA, n);
		n = putLine(cx, cy, 0f, yx, yy, 0f, TRIAD_Y_RGBA, n);
		n = putLine(cx, cy, 0f, zx, zy, 0f, TRIAD_Z_RGBA, n);
		boxLineScratch.flip();

		state.bindProgram(program.id());
		program.setMat4(gl, "uMvp", ortho2D);
		program.setInt(gl, "uLit", 0);
		program.setVec4(gl, "uOverrideColor", 0f, 0f, 0f, 0f);
		state.bindVao(lineVao);
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, lineVbo);
		gl.glBufferData(GL.GL_ARRAY_BUFFER, boxLineScratch.remaining(), boxLineScratch, GL2ES2.GL_STREAM_DRAW);
		gl.glLineWidth(Math.max(1.5f, ctx.dpiScale() * 1.5f));
		gl.glDrawArrays(GL.GL_LINES, 0, n);

		if (textPass != null) {
			textPass.renderHudText(ctx, "X", xx + (xx >= cx ? 2f : -8f), xy - 5f, TRIAD_X_RGBA, 9f);
			textPass.renderHudText(ctx, "Y", yx + (yx >= cx ? 2f : -8f), yy - 5f, TRIAD_Y_RGBA, 9f);
			textPass.renderHudText(ctx, "Z", zx + (zx >= cx ? 2f : -8f), zy - 5f, TRIAD_Z_RGBA, 9f);
		}
	}

	private void drawHoverToolbar(final GL4RenderGraph.RenderContext ctx, final OverlayPass overlayPass,
			final float plotX, final float plotY, final float plotW, final float plotH, final Chart3DViewState vs,
			final boolean showWireButton, final int bgRgba) {
		if (plotW < 120f || plotH < 60f) return;
		float totalW = 0f;
		for (int i = 0; i < TOOLBAR_LABELS.length; i++) {
			if (i == BTN_WIRE && !showWireButton) continue;
			if (totalW > 0f) totalW += TOOLBAR_GAP;
			totalW += TOOLBAR_WIDTHS[i];
		}
		if (totalW + 2f * TOOLBAR_PAD > plotW) return;

		final boolean dark = isDark(bgRgba);
		final int pillBg = dark ? packRgba(30, 41, 59, 210) : packRgba(248, 250, 252, 224);
		final int pillHover = dark ? packRgba(51, 65, 85, 235) : packRgba(226, 232, 240, 240);
		final int pillActive = packRgba(37, 99, 235, 230);
		final int pillBorder = dark ? packRgba(148, 163, 184, 90) : packRgba(100, 116, 139, 95);
		final int pillText = dark ? packRgba(241, 245, 249, 255) : packRgba(30, 41, 59, 255);
		final int activeText = packRgba(255, 255, 255, 255);

		float x = plotX + plotW - TOOLBAR_PAD - totalW;
		final float y = plotY + TOOLBAR_PAD;
		for (int i = 0; i < TOOLBAR_LABELS.length; i++) {
			if (i == BTN_WIRE && !showWireButton) continue;
			final float w = TOOLBAR_WIDTHS[i];
			final boolean active = (i == BTN_ORTHO && vs.ortho()) || (i == BTN_WIRE && vs.wireframe());
			final boolean hovered = vs.hoveredButton() == i;
			final int bg = active ? pillActive : (hovered ? pillHover : pillBg);
			overlayPass.drawRoundedPanelPublic(ctx, x, y, w, TOOLBAR_H, bg, pillBorder, 5f, 1f);
			if (textPass != null) {
				final String lbl = TOOLBAR_LABELS[i];
				textPass.renderHudText(ctx, lbl, x + (w - lbl.length() * 5.2f) * 0.5f, y + 4f,
						active ? activeText : pillText, 9.5f);
			}
			x += w + TOOLBAR_GAP;
		}
	}

	private int putLine(final float x0, final float y0, final float z0, final float x1, final float y1, final float z1,
			final int rgba, final int count) {
		final int needed = (count + 2) * Chart3DScene.LINE_VERTEX_STRIDE;
		if (boxLineScratch.capacity() < needed) {
			final ByteBuffer grown = ByteBuffer.allocateDirect(Math.max(needed, boxLineScratch.capacity() * 2))
					.order(ByteOrder.nativeOrder());
			boxLineScratch.flip();
			grown.put(boxLineScratch);
			boxLineScratch = grown;
		}
		boxLineScratch.putFloat(x0).putFloat(y0).putFloat(z0).putInt(rgba);
		boxLineScratch.putFloat(x1).putFloat(y1).putFloat(z1).putInt(rgba);
		return count + 2;
	}

	private static void putSolidQuad(final ByteBuffer buf, final float x0, final float y0, final float z0,
			final float x1, final float y1, final float z1, final float x2, final float y2, final float z2,
			final float x3, final float y3, final float z3, final int rgba) {
		putSolidVert(buf, x0, y0, z0, rgba);
		putSolidVert(buf, x1, y1, z1, rgba);
		putSolidVert(buf, x2, y2, z2, rgba);
		putSolidVert(buf, x0, y0, z0, rgba);
		putSolidVert(buf, x2, y2, z2, rgba);
		putSolidVert(buf, x3, y3, z3, rgba);
	}

	private static void putSolidVert(final ByteBuffer buf, final float x, final float y, final float z,
			final int rgba) {
		buf.putFloat(x).putFloat(y).putFloat(z).putFloat(0f).putFloat(0f).putFloat(1f).putInt(rgba);
	}

	private static boolean isDark(final int rgba) {
		final int a = (rgba >>> 24) & 0xFF;
		if (a < 32) return false;
		final float lum = 0.2126f * (rgba & 0xFF) + 0.7152f * ((rgba >>> 8) & 0xFF)
				+ 0.0722f * ((rgba >>> 16) & 0xFF);
		return lum < 110f;
	}

	private static int packRgba(final int r, final int g, final int b, final int a) {
		return (a << 24) | (b << 16) | (g << 8) | r;
	}

	public void dispose(final GL4 gl) {
		if (gl != null) {
			if (solidVao != 0) { singleId[0] = solidVao; gl.glDeleteVertexArrays(1, singleId, 0); }
			if (solidVbo != 0) { singleId[0] = solidVbo; gl.glDeleteBuffers(1, singleId, 0); }
			if (solidEbo != 0) { singleId[0] = solidEbo; gl.glDeleteBuffers(1, singleId, 0); }
			if (lineVao != 0) { singleId[0] = lineVao; gl.glDeleteVertexArrays(1, singleId, 0); }
			if (lineVbo != 0) { singleId[0] = lineVbo; gl.glDeleteBuffers(1, singleId, 0); }
		}
		solidVao = solidVbo = solidEbo = lineVao = lineVbo = 0;
		program = null;
		initialized = false;
	}
}
