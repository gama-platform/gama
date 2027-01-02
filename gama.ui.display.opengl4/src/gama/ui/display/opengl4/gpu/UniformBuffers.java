/*******************************************************************************************************
 *
 * UniformBuffers.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL4;

import gama.ui.display.opengl4.protocol.CameraState;
import gama.ui.display.opengl4.protocol.EffectSettings;
import gama.ui.display.opengl4.protocol.FrameDescriptor;
import gama.ui.display.opengl4.protocol.LightState;

/**
 * Manages the three {@code std140} Uniform Buffer Objects shared across all OpenGL 4.1 Core shaders:
 * {@code FrameUBO} (binding 0, 336 B), {@code LightsUBO} (binding 1, 1552 B), and {@code LayerUBO} (binding 2, 144 B).
 *
 * <p>
 * Backing direct {@link ByteBuffer}s are allocated once and reused across frames to keep per-frame uploads
 * allocation-free.
 * </p>
 */
public final class UniformBuffers {

	/** Fixed binding point for {@code FrameUBO}. */
	public static final int BINDING_FRAME = 0;

	/** Fixed binding point for {@code LightsUBO}. */
	public static final int BINDING_LIGHTS = 1;

	/** Fixed binding point for {@code LayerUBO}. */
	public static final int BINDING_LAYER = 2;

	/** Maximum number of lights stored in {@code LightsUBO}. */
	public static final int MAX_LIGHTS = 16;

	/** Maximum number of shadow matrices stored in {@code LightsUBO}. */
	public static final int MAX_SHADOWS = 4;

	/** Exact {@code std140} byte size of {@code FrameUBO}. */
	public static final int FRAME_UBO_SIZE = 368;

	/** Exact {@code std140} byte size of one {@code LightEntry} struct ({@code 5 x vec4}). */
	public static final int LIGHT_ENTRY_SIZE = 80;

	/** Exact {@code std140} byte size of {@code LightsUBO} ({@code 16 + 16*80 + 4*64}). */
	public static final int LIGHTS_UBO_SIZE = 16 + MAX_LIGHTS * LIGHT_ENTRY_SIZE + MAX_SHADOWS * 64;

	/** Exact {@code std140} byte size of {@code LayerUBO}. */
	public static final int LAYER_UBO_SIZE = 144;

	/** {@code FrameUBO} flag bit: scene lighting enabled. */
	public static final int FRAME_FLAG_LIGHTING_ON = 1;

	/** {@code FrameUBO} flag bit: global wireframe mode active. */
	public static final int FRAME_FLAG_WIREFRAME = 2;

	/** {@code FrameUBO} flag bit: map-order depth sorting active. */
	public static final int FRAME_FLAG_MAP_ORDER = 4;

	/** {@code FrameUBO} flag bit: orthographic projection active. */
	public static final int FRAME_FLAG_ORTHO = 8;

	/** {@code FrameUBO} flag bit: shadow mapping enabled. */
	public static final int FRAME_FLAG_SHADOWS = 16;

	/** {@code FrameUBO} flag bit: specular highlights enabled. */
	public static final int FRAME_FLAG_SPECULAR = 32;

	/** {@code FrameUBO} flag bit: current pass renders pick IDs. */
	public static final int FRAME_FLAG_PICKING_PASS = 64;

	/** {@code FrameUBO} flag bit: hemisphere sky/ground ambient lighting active. */
	public static final int FRAME_FLAG_HEMISPHERE = 128;

	/** {@code FrameUBO} flag bit: keep lit fragment output unclamped in HDR for tone mapping / exposure. */
	public static final int FRAME_FLAG_HDR_UNCLAMPED = 256;

	// FrameUBO std140 byte offsets
	private static final int FRAME_OFF_VIEW = 0;
	private static final int FRAME_OFF_PROJ = 64;
	private static final int FRAME_OFF_VIEW_PROJ = 128;
	private static final int FRAME_OFF_INV_VIEW_PROJ = 192;
	private static final int FRAME_OFF_CAMERA_TIME = 256;
	private static final int FRAME_OFF_VIEWPORT_DPI = 272;
	private static final int FRAME_OFF_AMBIENT_FLAGS = 288;
	private static final int FRAME_OFF_EFFECT_PARAMS = 304;
	private static final int FRAME_OFF_WORLD_DIMS = 320;
	private static final int FRAME_OFF_GROUND_TOON = 336;
	private static final int FRAME_OFF_EXTRA_EFFECTS = 352;

	// LightsUBO std140 byte offsets
	private static final int LIGHTS_OFF_COUNTS = 0;
	private static final int LIGHTS_OFF_ARRAY = 16;
	private static final int LIGHTS_OFF_SHADOW_MATS = LIGHTS_OFF_ARRAY + MAX_LIGHTS * LIGHT_ENTRY_SIZE;

	// LayerUBO std140 byte offsets
	private static final int LAYER_OFF_MODEL = 0;
	private static final int LAYER_OFF_NORMAL_MAT = 64;
	private static final int LAYER_OFF_PARAMS = 112;
	private static final int LAYER_OFF_TINT = 128;

	private final ByteBuffer frameBuffer = ByteBuffer.allocateDirect(FRAME_UBO_SIZE).order(ByteOrder.nativeOrder());
	private final ByteBuffer lightsBuffer = ByteBuffer.allocateDirect(LIGHTS_UBO_SIZE).order(ByteOrder.nativeOrder());
	private final ByteBuffer layerBuffer = ByteBuffer.allocateDirect(LAYER_UBO_SIZE).order(ByteOrder.nativeOrder());
	private final Matrix4f identityMat4 = new Matrix4f();
	private final int[] ubos = new int[3];

	private boolean initialized;

	/**
	 * Allocates the three UBOs, sizes them on the GPU, and binds them to bindings 0, 1, and 2.
	 *
	 * @param gl
	 *            current GL4 context
	 */
	public void initialize(final GL4 gl) {
		if (initialized) return;
		gl.glGenBuffers(3, ubos, 0);

		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_FRAME]);
		gl.glBufferData(GL2ES3.GL_UNIFORM_BUFFER, FRAME_UBO_SIZE, null, GL2ES3.GL_DYNAMIC_DRAW);

		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_LIGHTS]);
		gl.glBufferData(GL2ES3.GL_UNIFORM_BUFFER, LIGHTS_UBO_SIZE, null, GL2ES3.GL_DYNAMIC_DRAW);

		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_LAYER]);
		gl.glBufferData(GL2ES3.GL_UNIFORM_BUFFER, LAYER_UBO_SIZE, null, GL2ES3.GL_DYNAMIC_DRAW);

		bindAllUnchecked(gl);
		initialized = true;
	}

	/**
	 * Uploads per-frame camera, viewport, ambient/flag, effect, and world-dimension uniforms into {@code FrameUBO}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param view
	 *            view matrix (identity if {@code null})
	 * @param projection
	 *            projection matrix (identity if {@code null})
	 * @param viewProj
	 *            combined view-projection matrix (identity if {@code null})
	 * @param invViewProj
	 *            inverse view-projection matrix (identity if {@code null})
	 * @param camera
	 *            current camera state (may be {@code null})
	 * @param frame
	 *            current frame descriptor (may be {@code null})
	 * @param physW
	 *            physical framebuffer width in pixels
	 * @param physH
	 *            physical framebuffer height in pixels
	 * @param logicalW
	 *            logical viewport width in points/pixels
	 * @param logicalH
	 *            logical viewport height in points/pixels
	 * @param dpiScale
	 *            display DPI scale factor
	 * @param timeSeconds
	 *            elapsed animation time in seconds
	 * @param pickingPass
	 *            whether the current render pass outputs picking IDs
	 */
	public void uploadFrame(final GL4 gl, final Matrix4f view, final Matrix4f projection, final Matrix4f viewProj,
			final Matrix4f invViewProj, final CameraState camera, final FrameDescriptor frame, final float physW,
			final float physH, final float logicalW, final float logicalH, final float dpiScale,
			final float timeSeconds, final boolean pickingPass) {
		uploadFrame(gl, view, projection, viewProj, invViewProj, camera, frame, physW, physH, logicalW, logicalH,
				dpiScale, timeSeconds, camera != null ? camera.zNear() : 0.1f, pickingPass);
	}

	/**
	 * Uploads per-frame camera, viewport, ambient/flag, effect, and world-dimension uniforms into {@code FrameUBO}
	 * using an explicit effective near-plane distance.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param view
	 *            view matrix (identity if {@code null})
	 * @param projection
	 *            projection matrix (identity if {@code null})
	 * @param viewProj
	 *            combined view-projection matrix (identity if {@code null})
	 * @param invViewProj
	 *            inverse view-projection matrix (identity if {@code null})
	 * @param camera
	 *            current camera state (may be {@code null})
	 * @param frame
	 *            current frame descriptor (may be {@code null})
	 * @param physW
	 *            physical framebuffer width in pixels
	 * @param physH
	 *            physical framebuffer height in pixels
	 * @param logicalW
	 *            logical viewport width in points/pixels
	 * @param logicalH
	 *            logical viewport height in points/pixels
	 * @param dpiScale
	 *            display DPI scale factor
	 * @param timeSeconds
	 *            elapsed animation time in seconds
	 * @param effectiveZNear
	 *            effective clamped near-plane distance matching {@code projection}
	 * @param pickingPass
	 *            whether the current render pass outputs picking IDs
	 */
	public void uploadFrame(final GL4 gl, final Matrix4f view, final Matrix4f projection, final Matrix4f viewProj,
			final Matrix4f invViewProj, final CameraState camera, final FrameDescriptor frame, final float physW,
			final float physH, final float logicalW, final float logicalH, final float dpiScale,
			final float timeSeconds, final float effectiveZNear, final boolean pickingPass) {
		ensureInitialized(gl);

		frameBuffer.clear();
		(view != null ? view : identityMat4).get(FRAME_OFF_VIEW, frameBuffer);
		(projection != null ? projection : identityMat4).get(FRAME_OFF_PROJ, frameBuffer);
		(viewProj != null ? viewProj : identityMat4).get(FRAME_OFF_VIEW_PROJ, frameBuffer);
		(invViewProj != null ? invViewProj : identityMat4).get(FRAME_OFF_INV_VIEW_PROJ, frameBuffer);

		final float eyeX = camera != null ? camera.eyeX() : 0f;
		final float eyeY = camera != null ? camera.eyeY() : 0f;
		final float eyeZ = camera != null ? camera.eyeZ() : 0f;
		final float zNear = effectiveZNear;

		frameBuffer.putFloat(FRAME_OFF_CAMERA_TIME, eyeX);
		frameBuffer.putFloat(FRAME_OFF_CAMERA_TIME + 4, eyeY);
		frameBuffer.putFloat(FRAME_OFF_CAMERA_TIME + 8, eyeZ);
		frameBuffer.putFloat(FRAME_OFF_CAMERA_TIME + 12, timeSeconds);

		frameBuffer.putFloat(FRAME_OFF_VIEWPORT_DPI, physW);
		frameBuffer.putFloat(FRAME_OFF_VIEWPORT_DPI + 4, physH);
		frameBuffer.putFloat(FRAME_OFF_VIEWPORT_DPI + 8, logicalW);
		frameBuffer.putFloat(FRAME_OFF_VIEWPORT_DPI + 12, logicalH);

		final EffectSettings effects = frame != null && frame.effects() != null ? frame.effects() : EffectSettings.DEFAULT;
		int flags = 0;
		if (frame != null) {
			if (frame.lightingEnabled()) {
				flags |= FRAME_FLAG_LIGHTING_ON;
			}
			if (frame.wireframe()) {
				flags |= FRAME_FLAG_WIREFRAME;
			}
			if (frame.mapOrder()) {
				flags |= FRAME_FLAG_MAP_ORDER;
			}
			if (frame.ortho()) {
				flags |= FRAME_FLAG_ORTHO;
			}
		}
		if (camera != null && camera.ortho()) {
			flags |= FRAME_FLAG_ORTHO;
		}
		if (effects.shadows()) {
			flags |= FRAME_FLAG_SHADOWS;
		}
		if (effects.specular()) {
			flags |= FRAME_FLAG_SPECULAR;
		}
		if (pickingPass) {
			flags |= FRAME_FLAG_PICKING_PASS;
		}
		if (effects.hemisphere()) {
			flags |= FRAME_FLAG_HEMISPHERE;
		}
		if (effects.tonemap() || Math.abs(effects.exposure() - 1f) > 1e-3f) {
			flags |= FRAME_FLAG_HDR_UNCLAMPED;
		}

		frameBuffer.putFloat(FRAME_OFF_AMBIENT_FLAGS, frame != null ? frame.ambientR() : 1f);
		frameBuffer.putFloat(FRAME_OFF_AMBIENT_FLAGS + 4, frame != null ? frame.ambientG() : 1f);
		frameBuffer.putFloat(FRAME_OFF_AMBIENT_FLAGS + 8, frame != null ? frame.ambientB() : 1f);
		frameBuffer.putInt(FRAME_OFF_AMBIENT_FLAGS + 12, flags);

		frameBuffer.putFloat(FRAME_OFF_EFFECT_PARAMS, effects.aoIntensity());
		frameBuffer.putFloat(FRAME_OFF_EFFECT_PARAMS + 4, effects.bloomIntensity());
		frameBuffer.putFloat(FRAME_OFF_EFFECT_PARAMS + 8, Math.clamp(effects.shadowResolution(), 256, 4096));
		frameBuffer.putFloat(FRAME_OFF_EFFECT_PARAMS + 12, dpiScale);

		frameBuffer.putFloat(FRAME_OFF_WORLD_DIMS, frame != null ? frame.worldWidth() : 0f);
		frameBuffer.putFloat(FRAME_OFF_WORLD_DIMS + 4, frame != null ? frame.worldHeight() : 0f);
		frameBuffer.putFloat(FRAME_OFF_WORLD_DIMS + 8, frame != null ? frame.maxEnvDim() : 0f);
		frameBuffer.putFloat(FRAME_OFF_WORLD_DIMS + 12, zNear);

		final int groundRgba = effects.groundAmbientRgba();
		frameBuffer.putFloat(FRAME_OFF_GROUND_TOON, (groundRgba & 0xFF) / 255f);
		frameBuffer.putFloat(FRAME_OFF_GROUND_TOON + 4, ((groundRgba >>> 8) & 0xFF) / 255f);
		frameBuffer.putFloat(FRAME_OFF_GROUND_TOON + 8, ((groundRgba >>> 16) & 0xFF) / 255f);
		frameBuffer.putFloat(FRAME_OFF_GROUND_TOON + 12, effects.toonBands());

		frameBuffer.putFloat(FRAME_OFF_EXTRA_EFFECTS, effects.specularIntensity());
		frameBuffer.putFloat(FRAME_OFF_EXTRA_EFFECTS + 4, 0f);
		frameBuffer.putFloat(FRAME_OFF_EXTRA_EFFECTS + 8, 0f);
		frameBuffer.putFloat(FRAME_OFF_EXTRA_EFFECTS + 12, 0f);

		frameBuffer.position(0).limit(FRAME_UBO_SIZE);
		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_FRAME]);
		gl.glBufferSubData(GL2ES3.GL_UNIFORM_BUFFER, 0L, FRAME_UBO_SIZE, frameBuffer);
	}

	/**
	 * Updates {@code uEffectParams.z} in {@code FrameUBO} to match the actual allocated shadow-map resolution.
	 */
	public void updateShadowResolution(final GL4 gl, final int shadowResolution) {
		ensureInitialized(gl);
		frameBuffer.clear();
		frameBuffer.putFloat(FRAME_OFF_EFFECT_PARAMS + 8, Math.max(shadowResolution, 256));
		frameBuffer.position(FRAME_OFF_EFFECT_PARAMS + 8).limit(FRAME_OFF_EFFECT_PARAMS + 12);
		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_FRAME]);
		gl.glBufferSubData(GL2ES3.GL_UNIFORM_BUFFER, FRAME_OFF_EFFECT_PARAMS + 8L, Float.BYTES, frameBuffer);
		frameBuffer.clear();
	}

	/**
	 * Uploads up to {@link #MAX_LIGHTS} world-space lights and up to {@link #MAX_SHADOWS} shadow matrices into
	 * {@code LightsUBO}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param lights
	 *            active lights (may be {@code null})
	 * @param shadowMatrices
	 *            light view-projection shadow matrices (may be {@code null})
	 * @param shadowCount
	 *            number of valid shadow matrices in {@code shadowMatrices}
	 */
	public void uploadLights(final GL4 gl, final LightState[] lights, final Matrix4f[] shadowMatrices,
			final int shadowCount) {
		ensureInitialized(gl);

		final int validShadows = shadowMatrices == null ? 0 : Math.clamp(shadowCount, 0, Math.min(MAX_SHADOWS, shadowMatrices.length));
		int writtenLights = 0;
		int assignedShadows = 0;

		if (lights != null) {
			for (int i = 0; i < lights.length && writtenLights < MAX_LIGHTS; i++) {
				final LightState light = lights[i];
				if (light == null) {
					continue;
				}
				final int base = LIGHTS_OFF_ARRAY + writtenLights * LIGHT_ENTRY_SIZE;
				final boolean directional = light.kind() == LightState.KIND_DIRECTIONAL;

				// Store light position/direction in world space so lighting and shadow maps share one frame.
				lightsBuffer.putFloat(base, directional ? light.dx() : light.px());
				lightsBuffer.putFloat(base + 4, directional ? light.dy() : light.py());
				lightsBuffer.putFloat(base + 8, directional ? light.dz() : light.pz());
				lightsBuffer.putFloat(base + 12, directional ? 0f : 1f);

				lightsBuffer.putFloat(base + 16, light.r());
				lightsBuffer.putFloat(base + 20, light.g());
				lightsBuffer.putFloat(base + 24, light.b());
				lightsBuffer.putFloat(base + 28, light.kind());

				lightsBuffer.putFloat(base + 32, light.attenConst());
				lightsBuffer.putFloat(base + 36, light.attenLin());
				lightsBuffer.putFloat(base + 40, light.attenQuad());
				lightsBuffer.putFloat(base + 44, light.spotCutoffCos());

				lightsBuffer.putFloat(base + 48, light.dx());
				lightsBuffer.putFloat(base + 52, light.dy());
				lightsBuffer.putFloat(base + 56, light.dz());
				lightsBuffer.putFloat(base + 60, light.shadowBias());

				// Keep shadow slot assignment aligned with ShadowPass (directional and spot lights only).
				final boolean canCastShadow = light.castShadow()
						&& (light.kind() == LightState.KIND_DIRECTIONAL || light.kind() == LightState.KIND_SPOT);
				final int shadowIdx = canCastShadow && assignedShadows < validShadows ? assignedShadows++ : -1;
				lightsBuffer.putFloat(base + 64, shadowIdx);
				lightsBuffer.putFloat(base + 68, 0f);
				lightsBuffer.putFloat(base + 72, 0f);
				lightsBuffer.putFloat(base + 76, 0f);

				writtenLights++;
			}
		}

		lightsBuffer.putInt(LIGHTS_OFF_COUNTS, writtenLights);
		lightsBuffer.putInt(LIGHTS_OFF_COUNTS + 4, assignedShadows);
		lightsBuffer.putInt(LIGHTS_OFF_COUNTS + 8, 0);
		lightsBuffer.putInt(LIGHTS_OFF_COUNTS + 12, 0);

		for (int i = 0; i < MAX_SHADOWS; i++) {
			final Matrix4f m = i < validShadows && shadowMatrices[i] != null ? shadowMatrices[i] : identityMat4;
			m.get(LIGHTS_OFF_SHADOW_MATS + i * 64, lightsBuffer);
		}

		lightsBuffer.position(0).limit(LIGHTS_UBO_SIZE);
		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_LIGHTS]);
		gl.glBufferSubData(GL2ES3.GL_UNIFORM_BUFFER, 0L, LIGHTS_UBO_SIZE, lightsBuffer);
	}

	/**
	 * Uploads per-layer transform, normal matrix, opacity, Z offset, ID, and flags into {@code LayerUBO} with neutral
	 * tint {@code (1, 1, 1, 1)}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param model
	 *            layer model matrix (identity if {@code null})
	 * @param normalMat
	 *            layer 3x3 normal matrix (identity if {@code null})
	 * @param alpha
	 *            layer opacity
	 * @param zOffset
	 *            layer Z bias/offset
	 * @param layerId
	 *            numeric layer identifier
	 * @param layerFlags
	 *            bit-packed layer flags
	 */
	public void uploadLayer(final GL4 gl, final Matrix4f model, final Matrix3f normalMat, final float alpha,
			final float zOffset, final int layerId, final int layerFlags) {
		uploadLayer(gl, model, normalMat, alpha, zOffset, layerId, layerFlags, 1f, 1f, 1f, 1f);
	}

	/**
	 * Uploads per-layer uniforms including an explicit RGBA tint vector into {@code LayerUBO}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param model
	 *            layer model matrix (identity if {@code null})
	 * @param normalMat
	 *            layer 3x3 normal matrix (identity if {@code null})
	 * @param alpha
	 *            layer opacity
	 * @param zOffset
	 *            layer Z bias/offset
	 * @param layerId
	 *            numeric layer identifier
	 * @param layerFlags
	 *            bit-packed layer flags
	 * @param tintR
	 *            tint red multiplier
	 * @param tintG
	 *            tint green multiplier
	 * @param tintB
	 *            tint blue multiplier
	 * @param tintA
	 *            tint alpha multiplier
	 */
	public void uploadLayer(final GL4 gl, final Matrix4f model, final Matrix3f normalMat, final float alpha,
			final float zOffset, final int layerId, final int layerFlags, final float tintR, final float tintG,
			final float tintB, final float tintA) {
		ensureInitialized(gl);

		(model != null ? model : identityMat4).get(LAYER_OFF_MODEL, layerBuffer);

		// In std140, mat3 is stored as three vec4-aligned columns (48 bytes total).
		if (normalMat != null) {
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT, normalMat.m00);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 4, normalMat.m01);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 8, normalMat.m02);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 12, 0f);

			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 16, normalMat.m10);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 20, normalMat.m11);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 24, normalMat.m12);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 28, 0f);

			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 32, normalMat.m20);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 36, normalMat.m21);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 40, normalMat.m22);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 44, 0f);
		} else {
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT, 1f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 4, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 8, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 12, 0f);

			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 16, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 20, 1f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 24, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 28, 0f);

			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 32, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 36, 0f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 40, 1f);
			layerBuffer.putFloat(LAYER_OFF_NORMAL_MAT + 44, 0f);
		}

		layerBuffer.putFloat(LAYER_OFF_PARAMS, alpha);
		layerBuffer.putFloat(LAYER_OFF_PARAMS + 4, zOffset);
		layerBuffer.putInt(LAYER_OFF_PARAMS + 8, layerId);
		layerBuffer.putInt(LAYER_OFF_PARAMS + 12, layerFlags);

		layerBuffer.putFloat(LAYER_OFF_TINT, tintR);
		layerBuffer.putFloat(LAYER_OFF_TINT + 4, tintG);
		layerBuffer.putFloat(LAYER_OFF_TINT + 8, tintB);
		layerBuffer.putFloat(LAYER_OFF_TINT + 12, tintA);

		layerBuffer.position(0).limit(LAYER_UBO_SIZE);
		gl.glBindBuffer(GL2ES3.GL_UNIFORM_BUFFER, ubos[BINDING_LAYER]);
		gl.glBufferSubData(GL2ES3.GL_UNIFORM_BUFFER, 0L, LAYER_UBO_SIZE, layerBuffer);
	}

	/**
	 * Binds all three UBOs to their fixed {@code std140} binding points (0, 1, and 2).
	 *
	 * @param gl
	 *            current GL4 context
	 */
	public void bindAll(final GL4 gl) {
		ensureInitialized(gl);
		bindAllUnchecked(gl);
	}

	private void bindAllUnchecked(final GL4 gl) {
		gl.glBindBufferRange(GL2ES3.GL_UNIFORM_BUFFER, BINDING_FRAME, ubos[BINDING_FRAME], 0L, FRAME_UBO_SIZE);
		gl.glBindBufferRange(GL2ES3.GL_UNIFORM_BUFFER, BINDING_LIGHTS, ubos[BINDING_LIGHTS], 0L, LIGHTS_UBO_SIZE);
		gl.glBindBufferRange(GL2ES3.GL_UNIFORM_BUFFER, BINDING_LAYER, ubos[BINDING_LAYER], 0L, LAYER_UBO_SIZE);
	}

	/**
	 * Deletes all three UBOs and resets initialization state.
	 *
	 * @param gl
	 *            current GL4 context (may be {@code null} when tearing down after context loss)
	 */
	public void dispose(final GL4 gl) {
		if (initialized && gl != null) {
			gl.glDeleteBuffers(3, ubos, 0);
		}
		ubos[0] = 0;
		ubos[1] = 0;
		ubos[2] = 0;
		initialized = false;
	}

	private void ensureInitialized(final GL4 gl) {
		if (!initialized) {
			initialize(gl);
		}
	}
}
