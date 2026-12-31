/*******************************************************************************************************
 *
 * SnapshotPass.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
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

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.gpu.FramebufferPool;
import gama.ui.display.opengl4.gpu.GL4StateTracker;
import gama.ui.display.opengl4.renderer.GL4RenderGraph;

/**
 * Offscreen snapshot capture pass rendering the post-composite (and optionally keystone-warped) frame into
 * {@link FramebufferPool#getSnapshotFbo()} and reading back top-down packed {@code BGRA} / {@code TYPE_INT_ARGB} words.
 *
 * <p>
 * Pure GPU pass: zero simulation, agent, layer, AWT, JTS, or SWT references, zero {@code glGet*} calls, and zero
 * per-capture framebuffer allocation.
 * </p>
 */
public final class SnapshotPass implements GL4RenderGraph.SnapshotPass {

	private final CompositeKeystonePass compositePass;
	private IntBuffer readScratch;

	/** Creates a snapshot pass delegating final composition to {@code compositePass}. */
	public SnapshotPass(final CompositeKeystonePass compositePass) {
		this.compositePass = compositePass;
	}

	@Override
	public int[] capture(final GL4RenderGraph.RenderContext ctx, final int desiredW, final int desiredH) {
		if (ctx == null || ctx.frame() == null || desiredW <= 0 || desiredH <= 0 || compositePass == null) return null;

		final GL4 gl = ctx.gl();
		final GL4StateTracker state = ctx.state();
		final FramebufferPool fbos = ctx.framebuffers();

		fbos.ensureSnapshotBuffers(gl, desiredW, desiredH);
		final int snapFbo = fbos.getSnapshotFbo();
		final int snapW = fbos.getSnapshotWidth();
		final int snapH = fbos.getSnapshotHeight();
		if (snapFbo == 0 || snapW <= 0 || snapH <= 0) return null;

		final int snapPixels = Math.multiplyExact(snapW, snapH);
		final int outPixels = Math.multiplyExact(desiredW, desiredH);
		final IntBuffer buf = acquireScratch(snapPixels);
		final int[] out = new int[outPixels];

		try {
			compositePass.renderToFramebuffer(ctx, snapFbo, snapW, snapH);

			state.bindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, snapFbo);
			gl.glReadBuffer(GL.GL_COLOR_ATTACHMENT0);
			gl.glPixelStorei(GL.GL_PACK_ALIGNMENT, 4);
			buf.clear().limit(snapPixels);
			// Little-endian GL_BGRA + GL_UNSIGNED_INT_8_8_8_8_REV matches BufferedImage.TYPE_INT_ARGB (0xAARRGGBB).
			gl.glReadPixels(0, 0, snapW, snapH, GL.GL_BGRA, GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, buf);

			// Flip OpenGL bottom-up rows into top-down image order expected by GL4DisplaySurface.getImage().
			final int copyW = Math.min(snapW, desiredW);
			final int copyH = Math.min(snapH, desiredH);
			for (int y = 0; y < copyH; y++) {
				buf.position((snapH - 1 - y) * snapW);
				buf.get(out, y * desiredW, copyW);
			}
			return out;
		} finally {
			state.bindFramebuffer(GL.GL_FRAMEBUFFER, 0);
			state.setViewport(0, 0, ctx.physW(), ctx.physH());
		}
	}

	@Override
	public void dispose(final GL4 gl) {
		readScratch = null;
	}

	private IntBuffer acquireScratch(final int pixelCount) {
		if (readScratch == null || readScratch.capacity() < pixelCount) {
			readScratch = ByteBuffer.allocateDirect(Math.multiplyExact(pixelCount, Integer.BYTES))
					.order(ByteOrder.nativeOrder()).asIntBuffer();
		}
		return readScratch;
	}
}
