/*******************************************************************************************************
 *
 * GL4StateTracker.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.util.Arrays;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GL4;

/**
 * Per-context OpenGL 4.1 Core state shadow that eliminates redundant driver calls and avoids all {@code glGet*}
 * round-trips.
 *
 * <p>
 * Must only be accessed from the GL thread owning the attached {@link GL4} context.
 * </p>
 */
public final class GL4StateTracker {

	/** Number of texture image units tracked locally. */
	public static final int MAX_TEXTURE_UNITS = 16;

	private static final int UNSET = -1;

	private GL4 gl;

	private int boundProgram = UNSET;
	private int boundVao = UNSET;
	private int boundFboDraw = UNSET;
	private int boundFboRead = UNSET;

	private boolean depthTest;
	private boolean depthTestKnown;
	private boolean depthMask;
	private boolean depthMaskKnown;
	private int depthFunc = UNSET;

	private boolean cullFace;
	private boolean cullFaceKnown;
	private int cullFaceMode = UNSET;
	private int frontFace = UNSET;

	private boolean blendEnabled;
	private boolean blendKnown;
	private int blendSrcRgb = UNSET;
	private int blendDstRgb = UNSET;
	private int blendSrcAlpha = UNSET;
	private int blendDstAlpha = UNSET;

	private int polygonMode = UNSET;

	private int activeTextureUnit = UNSET;
	private final int[] boundTextures = new int[MAX_TEXTURE_UNITS];
	private final int[] boundTextureTargets = new int[MAX_TEXTURE_UNITS];

	private int viewportX;
	private int viewportY;
	private int viewportW = UNSET;
	private int viewportH = UNSET;

	private boolean scissorEnabled;
	private boolean scissorKnown;
	private int scissorX;
	private int scissorY;
	private int scissorW = UNSET;
	private int scissorH = UNSET;

	/** Creates an uninitialized state tracker with cleared cache sentinels. */
	public GL4StateTracker() {
		invalidate();
	}

	/**
	 * Attaches the current {@link GL4} instance without modifying GL state.
	 *
	 * @param gl
	 *            the current GL4 context interface
	 */
	public void attach(final GL4 gl) {
		this.gl = gl;
	}

	/**
	 * Returns the currently attached {@link GL4} interface.
	 *
	 * @return the attached GL4 instance, or {@code null} if not attached
	 */
	public GL4 getGL() { return gl; }

	/**
	 * Attaches {@code gl} and unconditionally applies known baseline OpenGL 4.1 Core defaults to both the driver and
	 * the local shadow fields.
	 *
	 * @param gl
	 *            the current GL4 context interface
	 */
	public void initializeDefaults(final GL4 gl) {
		this.gl = gl;

		boundProgram = 0;
		gl.glUseProgram(0);

		boundVao = 0;
		gl.glBindVertexArray(0);

		boundFboDraw = 0;
		boundFboRead = 0;
		gl.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0);

		depthTest = true;
		depthTestKnown = true;
		gl.glEnable(GL.GL_DEPTH_TEST);

		depthMask = true;
		depthMaskKnown = true;
		gl.glDepthMask(true);

		depthFunc = GL.GL_LEQUAL;
		gl.glDepthFunc(GL.GL_LEQUAL);

		blendEnabled = true;
		blendKnown = true;
		gl.glEnable(GL.GL_BLEND);

		blendSrcRgb = GL.GL_SRC_ALPHA;
		blendDstRgb = GL.GL_ONE_MINUS_SRC_ALPHA;
		blendSrcAlpha = GL.GL_SRC_ALPHA;
		blendDstAlpha = GL.GL_ONE_MINUS_SRC_ALPHA;
		gl.glBlendFuncSeparate(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_SRC_ALPHA,
				GL.GL_ONE_MINUS_SRC_ALPHA);

		cullFace = false;
		cullFaceKnown = true;
		gl.glDisable(GL.GL_CULL_FACE);

		cullFaceMode = GL.GL_BACK;
		gl.glCullFace(GL.GL_BACK);

		frontFace = GL.GL_CW;
		gl.glFrontFace(GL.GL_CW);

		polygonMode = GL2GL3.GL_FILL;
		gl.glPolygonMode(GL.GL_FRONT_AND_BACK, GL2GL3.GL_FILL);

		scissorEnabled = false;
		scissorKnown = true;
		scissorX = 0;
		scissorY = 0;
		scissorW = UNSET;
		scissorH = UNSET;
		gl.glDisable(GL.GL_SCISSOR_TEST);

		viewportX = 0;
		viewportY = 0;
		viewportW = UNSET;
		viewportH = UNSET;

		Arrays.fill(boundTextures, UNSET);
		Arrays.fill(boundTextureTargets, UNSET);
		activeTextureUnit = 0;
		boundTextures[0] = 0;
		boundTextureTargets[0] = GL.GL_TEXTURE_2D;
		gl.glActiveTexture(GL.GL_TEXTURE0);
		gl.glBindTexture(GL.GL_TEXTURE_2D, 0);
	}

	/**
	 * Binds a GLSL program if it differs from the tracked binding.
	 *
	 * @param program
	 *            program object name, or {@code 0}
	 */
	public void bindProgram(final int program) {
		if (boundProgram == program) return;
		gl.glUseProgram(program);
		boundProgram = program;
	}

	/**
	 * Binds a Vertex Array Object if it differs from the tracked binding.
	 *
	 * @param vao
	 *            VAO name, or {@code 0}
	 */
	public void bindVao(final int vao) {
		if (boundVao == vao) return;
		gl.glBindVertexArray(vao);
		boundVao = vao;
	}

	/**
	 * Binds a framebuffer to {@code GL_FRAMEBUFFER}, {@code GL_DRAW_FRAMEBUFFER}, or {@code GL_READ_FRAMEBUFFER} if it
	 * differs from the tracked target binding(s).
	 *
	 * @param target
	 *            framebuffer target constant
	 * @param fbo
	 *            framebuffer object name, or {@code 0} for the default framebuffer
	 */
	public void bindFramebuffer(final int target, final int fbo) {
		if (target == GL.GL_FRAMEBUFFER) {
			if (boundFboDraw == fbo && boundFboRead == fbo) return;
			gl.glBindFramebuffer(GL.GL_FRAMEBUFFER, fbo);
			boundFboDraw = fbo;
			boundFboRead = fbo;
		} else if (target == GL2ES3.GL_DRAW_FRAMEBUFFER) {
			if (boundFboDraw == fbo) return;
			gl.glBindFramebuffer(GL2ES3.GL_DRAW_FRAMEBUFFER, fbo);
			boundFboDraw = fbo;
		} else if (target == GL2ES3.GL_READ_FRAMEBUFFER) {
			if (boundFboRead == fbo) return;
			gl.glBindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, fbo);
			boundFboRead = fbo;
		} else {
			throw new IllegalArgumentException("Unsupported framebuffer target: " + target);
		}
	}

	/** Returns the currently tracked draw framebuffer name, or {@code 0} if unset. */
	public int getBoundDrawFramebuffer() { return boundFboDraw == UNSET ? 0 : boundFboDraw; }

	/** Returns the currently tracked viewport width in pixels, or {@code 0} if unset. */
	public int getViewportWidth() { return viewportW == UNSET ? 0 : viewportW; }

	/** Returns the currently tracked viewport height in pixels, or {@code 0} if unset. */
	public int getViewportHeight() { return viewportH == UNSET ? 0 : viewportH; }

	/**
	 * Updates depth test enable, depth write mask, and depth comparison function.
	 *
	 * @param test
	 *            whether {@code GL_DEPTH_TEST} is enabled
	 * @param write
	 *            whether depth buffer writes are enabled
	 * @param func
	 *            depth comparison function (e.g. {@link GL#GL_LEQUAL})
	 */
	public void setDepth(final boolean test, final boolean write, final int func) {
		if (!depthTestKnown || depthTest != test) {
			if (test) {
				gl.glEnable(GL.GL_DEPTH_TEST);
			} else {
				gl.glDisable(GL.GL_DEPTH_TEST);
			}
			depthTest = test;
			depthTestKnown = true;
		}
		setDepthMask(write);
		if (depthFunc != func) {
			gl.glDepthFunc(func);
			depthFunc = func;
		}
	}

	/**
	 * Updates the depth buffer write mask if changed.
	 *
	 * @param write
	 *            whether depth buffer writes are enabled
	 */
	public void setDepthMask(final boolean write) {
		if (!depthMaskKnown || depthMask != write) {
			gl.glDepthMask(write);
			depthMask = write;
			depthMaskKnown = true;
		}
	}

	/**
	 * Updates alpha blending state and separate RGB/alpha blend factors.
	 *
	 * @param enabled
	 *            whether {@code GL_BLEND} is enabled
	 * @param srcRgb
	 *            source RGB blend factor
	 * @param dstRgb
	 *            destination RGB blend factor
	 * @param srcAlpha
	 *            source alpha blend factor
	 * @param dstAlpha
	 *            destination alpha blend factor
	 */
	public void setBlend(final boolean enabled, final int srcRgb, final int dstRgb, final int srcAlpha,
			final int dstAlpha) {
		if (!blendKnown || blendEnabled != enabled) {
			if (enabled) {
				gl.glEnable(GL.GL_BLEND);
			} else {
				gl.glDisable(GL.GL_BLEND);
			}
			blendEnabled = enabled;
			blendKnown = true;
		}
		if (enabled && (blendSrcRgb != srcRgb || blendDstRgb != dstRgb || blendSrcAlpha != srcAlpha
				|| blendDstAlpha != dstAlpha)) {
			gl.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
			blendSrcRgb = srcRgb;
			blendDstRgb = dstRgb;
			blendSrcAlpha = srcAlpha;
			blendDstAlpha = dstAlpha;
		}
	}

	/**
	 * Convenience overload setting identical RGB and alpha blend factors.
	 *
	 * @param enabled
	 *            whether {@code GL_BLEND} is enabled
	 * @param src
	 *            source blend factor
	 * @param dst
	 *            destination blend factor
	 */
	public void setBlend(final boolean enabled, final int src, final int dst) {
		setBlend(enabled, src, dst, src, dst);
	}

	/**
	 * Updates face culling state, cull mode, and front-face winding order.
	 *
	 * @param enabled
	 *            whether {@code GL_CULL_FACE} is enabled
	 * @param mode
	 *            culled face mode (e.g. {@link GL#GL_BACK})
	 * @param frontFace
	 *            winding order ({@link GL#GL_CW} or {@link GL#GL_CCW})
	 */
	public void setCull(final boolean enabled, final int mode, final int frontFace) {
		if (!cullFaceKnown || cullFace != enabled) {
			if (enabled) {
				gl.glEnable(GL.GL_CULL_FACE);
			} else {
				gl.glDisable(GL.GL_CULL_FACE);
			}
			cullFace = enabled;
			cullFaceKnown = true;
		}
		if (enabled && cullFaceMode != mode) {
			gl.glCullFace(mode);
			cullFaceMode = mode;
		}
		setFrontFace(frontFace);
	}

	/**
	 * Updates the front-face winding order if changed.
	 *
	 * @param frontFace
	 *            winding order ({@link GL#GL_CW} or {@link GL#GL_CCW})
	 */
	public void setFrontFace(final int frontFace) {
		if (this.frontFace != frontFace) {
			gl.glFrontFace(frontFace);
			this.frontFace = frontFace;
		}
	}

	/**
	 * Updates the rasterization polygon mode for {@code GL_FRONT_AND_BACK}.
	 *
	 * @param mode
	 *            polygon mode (e.g. {@link GL2GL3#GL_FILL} or {@link GL2GL3#GL_LINE})
	 */
	public void setPolygonMode(final int mode) {
		if (polygonMode != mode) {
			gl.glPolygonMode(GL.GL_FRONT_AND_BACK, mode);
			polygonMode = mode;
		}
	}

	/**
	 * Updates scissor test enable and scissor rectangle.
	 *
	 * @param enabled
	 *            whether {@code GL_SCISSOR_TEST} is enabled
	 * @param x
	 *            scissor rectangle X in pixels
	 * @param y
	 *            scissor rectangle Y in pixels
	 * @param w
	 *            scissor rectangle width in pixels
	 * @param h
	 *            scissor rectangle height in pixels
	 */
	public void setScissor(final boolean enabled, final int x, final int y, final int w, final int h) {
		if (!scissorKnown || scissorEnabled != enabled) {
			if (enabled) {
				gl.glEnable(GL.GL_SCISSOR_TEST);
			} else {
				gl.glDisable(GL.GL_SCISSOR_TEST);
			}
			scissorEnabled = enabled;
			scissorKnown = true;
		}
		if (enabled && (scissorX != x || scissorY != y || scissorW != w || scissorH != h)) {
			gl.glScissor(x, y, w, h);
			scissorX = x;
			scissorY = y;
			scissorW = w;
			scissorH = h;
		}
	}

	/** Disables {@code GL_SCISSOR_TEST} if currently enabled or unknown. */
	public void disableScissor() {
		if (!scissorKnown || scissorEnabled) {
			gl.glDisable(GL.GL_SCISSOR_TEST);
			scissorEnabled = false;
			scissorKnown = true;
		}
	}

	/**
	 * Activates texture unit {@code unit} and binds {@code textureId} to {@code target} if needed.
	 *
	 * @param unit
	 *            zero-based texture unit index ({@code 0 <= unit < MAX_TEXTURE_UNITS})
	 * @param target
	 *            texture target (e.g. {@link GL#GL_TEXTURE_2D})
	 * @param textureId
	 *            OpenGL texture object name, or {@code 0}
	 */
	public void bindTexture(final int unit, final int target, final int textureId) {
		if (unit < 0 || unit >= MAX_TEXTURE_UNITS) {
			throw new IllegalArgumentException("Texture unit out of range [0, " + MAX_TEXTURE_UNITS + "): " + unit);
		}
		final boolean unitChanged = activeTextureUnit != unit;
		final boolean bindingChanged = boundTextureTargets[unit] != target || boundTextures[unit] != textureId;
		if (!unitChanged && !bindingChanged) return;
		if (unitChanged) {
			gl.glActiveTexture(GL.GL_TEXTURE0 + unit);
			activeTextureUnit = unit;
		}
		if (bindingChanged) {
			gl.glBindTexture(target, textureId);
			boundTextureTargets[unit] = target;
			boundTextures[unit] = textureId;
		}
	}

	/**
	 * Updates the GL viewport rectangle if changed.
	 *
	 * @param x
	 *            viewport X in pixels
	 * @param y
	 *            viewport Y in pixels
	 * @param width
	 *            viewport width in pixels
	 * @param height
	 *            viewport height in pixels
	 */
	public void setViewport(final int x, final int y, final int width, final int height) {
		if (viewportX != x || viewportY != y || viewportW != width || viewportH != height) {
			gl.glViewport(x, y, width, height);
			viewportX = x;
			viewportY = y;
			viewportW = width;
			viewportH = height;
		}
	}

	/**
	 * Unconditionally re-applies all tracked state to {@link GL4} after external code (such as JOGL Curve/Text
	 * rendering) may have mutated OpenGL state, without issuing any {@code glGet*} queries.
	 */
	public void resetAfterExternalDraw() {
		if (gl == null) return;

		if (boundFboDraw != UNSET && boundFboDraw == boundFboRead) {
			gl.glBindFramebuffer(GL.GL_FRAMEBUFFER, boundFboDraw);
		} else {
			if (boundFboDraw != UNSET) {
				gl.glBindFramebuffer(GL2ES3.GL_DRAW_FRAMEBUFFER, boundFboDraw);
			}
			if (boundFboRead != UNSET) {
				gl.glBindFramebuffer(GL2ES3.GL_READ_FRAMEBUFFER, boundFboRead);
			}
		}

		if (viewportW != UNSET && viewportH != UNSET) {
			gl.glViewport(viewportX, viewportY, viewportW, viewportH);
		}

		if (scissorKnown) {
			if (scissorEnabled) {
				gl.glEnable(GL.GL_SCISSOR_TEST);
				if (scissorW != UNSET && scissorH != UNSET) {
					gl.glScissor(scissorX, scissorY, scissorW, scissorH);
				}
			} else {
				gl.glDisable(GL.GL_SCISSOR_TEST);
			}
		}

		if (boundVao != UNSET) {
			gl.glBindVertexArray(boundVao);
		}

		if (boundProgram != UNSET) {
			gl.glUseProgram(boundProgram);
		}

		for (int i = 0; i < MAX_TEXTURE_UNITS; i++) {
			if (boundTextures[i] != UNSET && boundTextureTargets[i] != UNSET) {
				gl.glActiveTexture(GL.GL_TEXTURE0 + i);
				gl.glBindTexture(boundTextureTargets[i], boundTextures[i]);
			}
		}
		if (activeTextureUnit != UNSET) {
			gl.glActiveTexture(GL.GL_TEXTURE0 + activeTextureUnit);
		}

		if (depthTestKnown) {
			if (depthTest) {
				gl.glEnable(GL.GL_DEPTH_TEST);
			} else {
				gl.glDisable(GL.GL_DEPTH_TEST);
			}
		}
		if (depthMaskKnown) {
			gl.glDepthMask(depthMask);
		}
		if (depthFunc != UNSET) {
			gl.glDepthFunc(depthFunc);
		}

		if (blendKnown) {
			if (blendEnabled) {
				gl.glEnable(GL.GL_BLEND);
			} else {
				gl.glDisable(GL.GL_BLEND);
			}
		}
		if (blendSrcRgb != UNSET && blendDstRgb != UNSET && blendSrcAlpha != UNSET && blendDstAlpha != UNSET) {
			gl.glBlendFuncSeparate(blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha);
		}

		if (cullFaceKnown) {
			if (cullFace) {
				gl.glEnable(GL.GL_CULL_FACE);
			} else {
				gl.glDisable(GL.GL_CULL_FACE);
			}
		}
		if (cullFaceMode != UNSET) {
			gl.glCullFace(cullFaceMode);
		}
		if (frontFace != UNSET) {
			gl.glFrontFace(frontFace);
		}

		if (polygonMode != UNSET) {
			gl.glPolygonMode(GL.GL_FRONT_AND_BACK, polygonMode);
		}
	}

	/**
	 * Clears cached texture unit bindings matching a deleted texture object so a subsequently reused GL texture ID is
	 * never skipped as a false cache hit.
	 *
	 * @param textureId
	 *            deleted OpenGL texture object name
	 */
	public void onTextureDeleted(final int textureId) {
		if (textureId == 0) return;
		for (int i = 0; i < MAX_TEXTURE_UNITS; i++) {
			if (boundTextures[i] == textureId) {
				boundTextures[i] = 0;
				boundTextureTargets[i] = UNSET;
			}
		}
	}

	/**
	 * Resets cached draw/read framebuffer bindings matching a deleted FBO so a subsequently reused GL framebuffer ID
	 * is never skipped as a false cache hit.
	 *
	 * @param fboId
	 *            deleted OpenGL framebuffer object name
	 */
	public void onFramebufferDeleted(final int fboId) {
		if (fboId == 0) return;
		if (boundFboDraw == fboId) {
			boundFboDraw = 0;
		}
		if (boundFboRead == fboId) {
			boundFboRead = 0;
		}
	}

	/** Clears all cached state sentinels (for example when the GL context is destroyed or recreated). */
	public void invalidate() {
		boundProgram = UNSET;
		boundVao = UNSET;
		boundFboDraw = UNSET;
		boundFboRead = UNSET;

		depthTest = false;
		depthTestKnown = false;
		depthMask = false;
		depthMaskKnown = false;
		depthFunc = UNSET;

		cullFace = false;
		cullFaceKnown = false;
		cullFaceMode = UNSET;
		frontFace = UNSET;

		blendEnabled = false;
		blendKnown = false;
		blendSrcRgb = UNSET;
		blendDstRgb = UNSET;
		blendSrcAlpha = UNSET;
		blendDstAlpha = UNSET;

		polygonMode = UNSET;

		activeTextureUnit = UNSET;
		Arrays.fill(boundTextures, UNSET);
		Arrays.fill(boundTextureTargets, UNSET);

		viewportX = 0;
		viewportY = 0;
		viewportW = UNSET;
		viewportH = UNSET;

		scissorEnabled = false;
		scissorKnown = false;
		scissorX = 0;
		scissorY = 0;
		scissorW = UNSET;
		scissorH = UNSET;
	}
}
