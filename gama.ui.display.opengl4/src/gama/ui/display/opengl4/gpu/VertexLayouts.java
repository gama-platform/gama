/*******************************************************************************************************
 *
 * VertexLayouts.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.nio.ByteBuffer;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL4;

/**
 * Shared OpenGL 4.1 Core vertex attribute layout constants, bit-packing helpers, and VAO configuration utilities for
 * meshes, instanced draws, polylines, and 2D SDF quads.
 *
 * <p>
 * All byte layouts assume native little-endian {@link ByteBuffer} ordering so packed {@code RGBA8}, {@code half2}, and
 * {@code INT_2_10_10_10_REV} words match OpenGL attribute decoding without runtime swizzling.
 * </p>
 */
public final class VertexLayouts {

	// -------------------------------------------------------------------------
	// Compact static/dynamic mesh vertex layout (24 bytes)
	// -------------------------------------------------------------------------

	/** Byte stride of one packed mesh vertex. */
	public static final int MESH_STRIDE = 24;

	/** Offset in bytes of {@code aPos} ({@code vec3}, {@code 3 x GL_FLOAT}). */
	public static final int MESH_OFFSET_POS = 0;

	/** Offset in bytes of {@code aNormal} ({@code 4 x GL_INT_2_10_10_10_REV}, normalized). */
	public static final int MESH_OFFSET_NORMAL = 12;

	/** Offset in bytes of {@code aColor} ({@code 4 x GL_UNSIGNED_BYTE}, normalized). */
	public static final int MESH_OFFSET_COLOR = 16;

	/** Offset in bytes of {@code aTexCoord} ({@code 2 x GL_HALF_FLOAT}, unnormalized). */
	public static final int MESH_OFFSET_TEXCOORD = 20;

	/** Attribute location for mesh vertex position. */
	public static final int ATTR_MESH_POS = 0;

	/** Attribute location for mesh vertex normal. */
	public static final int ATTR_MESH_NORMAL = 1;

	/** Attribute location for mesh vertex color. */
	public static final int ATTR_MESH_COLOR = 2;

	/** Attribute location for mesh vertex texture coordinates. */
	public static final int ATTR_MESH_TEXCOORD = 3;

	/** Attribute location for optional per-vertex unsigned integer pick ID (separate VBO). */
	public static final int ATTR_MESH_PICK_ID = 4;

	// -------------------------------------------------------------------------
	// Instanced draw attribute layout (80 bytes = 20 floats = 5 x vec4, divisor 1)
	// -------------------------------------------------------------------------

	/** Float stride of one instance record. */
	public static final int INSTANCE_STRIDE_FLOATS = 20;

	/** Byte stride of one instance record. */
	public static final int INSTANCE_STRIDE = 80;

	/** Offset in bytes of {@code iModelRow0} ({@code vec4}). */
	public static final int INSTANCE_OFFSET_MODEL_ROW0 = 0;

	/** Offset in bytes of {@code iModelRow1} ({@code vec4}). */
	public static final int INSTANCE_OFFSET_MODEL_ROW1 = 16;

	/** Offset in bytes of {@code iModelRow2} ({@code vec4}). */
	public static final int INSTANCE_OFFSET_MODEL_ROW2 = 32;

	/** Offset in bytes of {@code iColorHalo} ({@code uvec4}: fill, halo, half2(haloW, glow), flags|pickId). */
	public static final int INSTANCE_OFFSET_COLOR_HALO = 48;

	/** Offset in bytes of {@code iUvRect} ({@code vec4}: u0, v0, uScale, vScale). */
	public static final int INSTANCE_OFFSET_UV_RECT = 64;

	/** Attribute location for instance affine model matrix row 0. */
	public static final int ATTR_INSTANCE_MODEL_ROW0 = 5;

	/** Attribute location for instance affine model matrix row 1. */
	public static final int ATTR_INSTANCE_MODEL_ROW1 = 6;

	/** Attribute location for instance affine model matrix row 2. */
	public static final int ATTR_INSTANCE_MODEL_ROW2 = 7;

	/** Attribute location for instance packed colors, halo/glow parameters, and flags/pick ID. */
	public static final int ATTR_INSTANCE_COLOR_HALO = 8;

	/** Attribute location for instance UV sub-rectangle / texture layer metadata. */
	public static final int ATTR_INSTANCE_UV_RECT = 9;

	/** Bit mask for the 24-bit pick ID stored in the low bits of {@code iColorHalo.w} and metadata words. */
	public static final int PICK_ID_MASK = 0x00FFFFFF;

	// Instance flags live in bits 24..29 so they never collide with the 24-bit pick ID mask (matching SDF_FLAG_*).
	/** Instance flag: enable lighting calculations. */
	public static final int FLAG_LIT = 1 << 24;

	/** Instance flag: geometry participates in shadow-map rendering. */
	public static final int FLAG_CAST_SHADOW = 1 << 25;

	/** Instance flag: highlight as selected. */
	public static final int FLAG_SELECTED = 1 << 26;

	/** Instance flag: sample bound texture using UV coordinates. */
	public static final int FLAG_TEXTURED = 1 << 27;

	/** Instance flag: texture RGB channels are premultiplied by alpha. */
	public static final int FLAG_PREMULTIPLY = 1 << 28;

	/** Instance flag: {@code iUvRect} addresses a texture-atlas sub-rectangle. */
	public static final int FLAG_ATLAS_UV = 1 << 29;

	// -------------------------------------------------------------------------
	// Instanced polyline segment layout (64 bytes = 16 floats, divisor 1)
	// -------------------------------------------------------------------------

	/** Float stride of one polyline segment record. */
	public static final int POLYLINE_STRIDE_FLOATS = 16;

	/** Byte stride of one polyline segment record. */
	public static final int POLYLINE_STRIDE = 64;

	/** Attribute location for previous polyline point ({@code vec3} at offset 0). */
	public static final int ATTR_POLYLINE_PREV = 0;

	/** Attribute location for segment start point A ({@code vec3} at offset 12). */
	public static final int ATTR_POLYLINE_POS_A = 1;

	/** Attribute location for segment end point B ({@code vec3} at offset 24). */
	public static final int ATTR_POLYLINE_POS_B = 2;

	/** Attribute location for next polyline point ({@code vec3} at offset 36). */
	public static final int ATTR_POLYLINE_NEXT = 3;

	/**
	 * Attribute location for segment metadata ({@code uvec4} at offset 48: {@code .x = rgba8},
	 * {@code .y = floatBitsToUint(widthPx)}, {@code .z = floatBitsToUint(distA)}, {@code .w = flagsAndPickId}).
	 */
	public static final int ATTR_POLYLINE_META = 4;

	/** Bit shift for polyline cap style inside {@code aMeta.w}. */
	public static final int POLY_CAP_SHIFT = 24;

	/** Bit shift for polyline join style inside {@code aMeta.w}. */
	public static final int POLY_JOIN_SHIFT = 26;

	/** Bit shift for polyline stroke style inside {@code aMeta.w}. */
	public static final int POLY_STYLE_SHIFT = 28;

	/** Polyline cap style: round (bits 24..25). */
	public static final int POLYLINE_CAP_ROUND = 0;

	/** Polyline cap style: flat/butt (bits 24..25). */
	public static final int POLYLINE_CAP_FLAT = 1;

	/** Polyline cap style: square (bits 24..25). */
	public static final int POLYLINE_CAP_SQUARE = 2;

	/** Polyline join style: round (bits 26..27). */
	public static final int POLYLINE_JOIN_ROUND = 0;

	/** Polyline join style: miter (bits 26..27). */
	public static final int POLYLINE_JOIN_MITER = 1;

	/** Polyline join style: bevel (bits 26..27). */
	public static final int POLYLINE_JOIN_BEVEL = 2;

	/** Polyline stroke style: solid (bits 28..29). */
	public static final int POLYLINE_STYLE_SOLID = 0;

	/** Polyline stroke style: dashed (bits 28..29). */
	public static final int POLYLINE_STYLE_DASHED = 1;

	/** Polyline stroke style: dotted (bits 28..29). */
	public static final int POLYLINE_STYLE_DOTTED = 2;

	/** Polyline flag bit indicating {@code aPrev} is valid. */
	public static final int POLY_FLAG_HAS_PREV = 1 << 30;

	/** Polyline flag bit indicating {@code aNext} is valid. */
	public static final int POLY_FLAG_HAS_NEXT = 1 << 31;

	/** Alias of {@link #POLY_FLAG_HAS_PREV}. */
	public static final int POLYLINE_FLAG_HAS_PREV = POLY_FLAG_HAS_PREV;

	/** Alias of {@link #POLY_FLAG_HAS_NEXT}. */
	public static final int POLYLINE_FLAG_HAS_NEXT = POLY_FLAG_HAS_NEXT;

	// -------------------------------------------------------------------------
	// Instanced 2D SDF quad layout (48 bytes = 12 floats = 3 x vec4, divisor 1)
	// -------------------------------------------------------------------------

	/** Float stride of one 2D SDF quad record. */
	public static final int SDF2D_STRIDE_FLOATS = 12;

	/** Byte stride of one 2D SDF quad record. */
	public static final int SDF2D_STRIDE = 48;

	/** SDF2D flag bit: draw interior fill. */
	public static final int SDF_FLAG_FILLED = 1 << 24;

	/** SDF2D flag bit: draw border stroke. */
	public static final int SDF_FLAG_BORDER = 1 << 25;

	/** SDF2D flag bit: draw outer halo. */
	public static final int SDF_FLAG_HALO = 1 << 26;

	/** SDF2D flag bit: highlight as selected. */
	public static final int SDF_FLAG_SELECTED = 1 << 27;

	/** SDF2D flag bit: apply scene lighting. */
	public static final int SDF_FLAG_LIT = 1 << 28;

	/** SDF2D flag bit: render as circle/ellipse instead of rounded rectangle. */
	public static final int SDF_FLAG_CIRCLE = 1 << 29;

	/** Attribute location for {@code (centerX, centerY, centerZ, halfW)} ({@code vec4} at offset 0). */
	public static final int ATTR_SDF2D_CENTER_HALF_W = 0;

	/** Attribute location for {@code (halfH, cornerRadius, borderWidthPx, haloWidthPx)} ({@code vec4} at offset 16). */
	public static final int ATTR_SDF2D_PARAMS = 1;

	/**
	 * Attribute location for {@code (fillRgba8, borderRgba8, haloRgba8, pickIdAndFlags)} ({@code uvec4} at offset 32).
	 */
	public static final int ATTR_SDF2D_COLORS_PICK = 2;

	private VertexLayouts() {}

	/**
	 * Packs a 3D normal vector into signed normalized {@code GL_INT_2_10_10_10_REV} format ({@code w = 0}).
	 *
	 * <p>
	 * Non-finite or zero-length inputs default to {@code (0, 0, 1)}. Components are normalized using double precision
	 * before quantization to {@code [-511, 511]} to avoid float overflow/underflow.
	 * </p>
	 *
	 * @param nx
	 *            normal X component
	 * @param ny
	 *            normal Y component
	 * @param nz
	 *            normal Z component
	 * @return packed 32-bit word matching {@code GL_INT_2_10_10_10_REV}
	 */
	public static int packNormal1010102(final float nx, final float ny, final float nz) {
		double x = nx;
		double y = ny;
		double z = nz;
		final double lenSq = x * x + y * y + z * z;
		if (lenSq == 0.0 || !Double.isFinite(lenSq)) {
			x = 0.0;
			y = 0.0;
			z = 1.0;
		} else {
			final double invLen = 1.0 / Math.sqrt(lenSq);
			x *= invLen;
			y *= invLen;
			z *= invLen;
		}
		final int qx = Math.clamp(Math.round((float) (x * 511.0)), -511, 511);
		final int qy = Math.clamp(Math.round((float) (y * 511.0)), -511, 511);
		final int qz = Math.clamp(Math.round((float) (z * 511.0)), -511, 511);
		return (qx & 0x3FF) | ((qy & 0x3FF) << 10) | ((qz & 0x3FF) << 20);
	}

	/**
	 * Packs two IEEE 754 binary16 half-float values into a single 32-bit word (little-endian: {@code u} in low 16 bits,
	 * {@code v} in high 16 bits).
	 *
	 * @param u
	 *            first half-float value
	 * @param v
	 *            second half-float value
	 * @return packed 32-bit {@code half2} word
	 */
	public static int packHalf2(final float u, final float v) {
		final int lo = Float.floatToFloat16(u) & 0xFFFF;
		final int hi = Float.floatToFloat16(v) & 0xFFFF;
		return lo | (hi << 16);
	}

	/**
	 * Packs four 8-bit RGBA channels in little-endian order matching {@code 4 x GL_UNSIGNED_BYTE}.
	 *
	 * @param r
	 *            red channel {@code [0, 255]}
	 * @param g
	 *            green channel {@code [0, 255]}
	 * @param b
	 *            blue channel {@code [0, 255]}
	 * @param a
	 *            alpha channel {@code [0, 255]}
	 * @return packed 32-bit RGBA8 word
	 */
	public static int packRgba8(final int r, final int g, final int b, final int a) {
		return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
	}

	/**
	 * Writes one compact 24-byte mesh vertex at the current position of {@code dst}.
	 *
	 * <p>
	 * {@code dst} must use native/little-endian byte order.
	 * </p>
	 *
	 * @param dst
	 *            destination byte buffer with at least {@link #MESH_STRIDE} bytes remaining
	 * @param x
	 *            position X
	 * @param y
	 *            position Y
	 * @param z
	 *            position Z
	 * @param nx
	 *            normal X
	 * @param ny
	 *            normal Y
	 * @param nz
	 *            normal Z
	 * @param rgba8
	 *            packed RGBA8 color (see {@link #packRgba8(int, int, int, int)})
	 * @param u
	 *            texture coordinate U
	 * @param v
	 *            texture coordinate V
	 */
	public static void writeMeshVertex(final ByteBuffer dst, final float x, final float y, final float z,
			final float nx, final float ny, final float nz, final int rgba8, final float u, final float v) {
		dst.putFloat(x);
		dst.putFloat(y);
		dst.putFloat(z);
		dst.putInt(packNormal1010102(nx, ny, nz));
		dst.putInt(rgba8);
		dst.putInt(packHalf2(u, v));
	}

	/**
	 * Configures mesh vertex attributes 0..3 (and optional per-vertex pick ID attribute 4) plus the element index buffer
	 * on the currently bound VAO.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param vertexVbo
	 *            VBO containing tightly packed 24-byte mesh vertices
	 * @param indexVbo
	 *            IBO containing 32-bit unsigned triangle indices
	 * @param optPickIdVbo
	 *            optional VBO containing 32-bit unsigned per-vertex pick IDs, or {@code <= 0} to disable attribute 4
	 */
	public static void configureMeshVao(final GL4 gl, final int vertexVbo, final int indexVbo, final int optPickIdVbo) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, vertexVbo);

		gl.glEnableVertexAttribArray(ATTR_MESH_POS);
		gl.glVertexAttribPointer(ATTR_MESH_POS, 3, GL.GL_FLOAT, false, MESH_STRIDE, MESH_OFFSET_POS);

		gl.glEnableVertexAttribArray(ATTR_MESH_NORMAL);
		// OpenGL 4.1 requires size 4 for GL_INT_2_10_10_10_REV attribute pointers; w bits are packed as 0.
		gl.glVertexAttribPointer(ATTR_MESH_NORMAL, 4, GL4.GL_INT_2_10_10_10_REV, true, MESH_STRIDE, MESH_OFFSET_NORMAL);

		gl.glEnableVertexAttribArray(ATTR_MESH_COLOR);
		gl.glVertexAttribPointer(ATTR_MESH_COLOR, 4, GL.GL_UNSIGNED_BYTE, true, MESH_STRIDE, MESH_OFFSET_COLOR);

		gl.glEnableVertexAttribArray(ATTR_MESH_TEXCOORD);
		gl.glVertexAttribPointer(ATTR_MESH_TEXCOORD, 2, GL.GL_HALF_FLOAT, false, MESH_STRIDE, MESH_OFFSET_TEXCOORD);

		if (optPickIdVbo > 0) {
			gl.glBindBuffer(GL.GL_ARRAY_BUFFER, optPickIdVbo);
			gl.glEnableVertexAttribArray(ATTR_MESH_PICK_ID);
			gl.glVertexAttribIPointer(ATTR_MESH_PICK_ID, 1, GL.GL_UNSIGNED_INT, Integer.BYTES, 0L);
		} else {
			gl.glDisableVertexAttribArray(ATTR_MESH_PICK_ID);
		}

		gl.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, indexVbo);
	}

	/**
	 * Configures per-instance attributes 5..9 (divisor 1) on the currently bound VAO starting at
	 * {@code baseByteOffset} inside {@code instanceVbo}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param instanceVbo
	 *            VBO containing packed 80-byte instance records
	 * @param baseByteOffset
	 *            byte offset to the first instance record in {@code instanceVbo}
	 */
	public static void configureInstanceAttributes(final GL4 gl, final int instanceVbo, final long baseByteOffset) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, instanceVbo);

		gl.glEnableVertexAttribArray(ATTR_INSTANCE_MODEL_ROW0);
		gl.glVertexAttribPointer(ATTR_INSTANCE_MODEL_ROW0, 4, GL.GL_FLOAT, false, INSTANCE_STRIDE,
				baseByteOffset + INSTANCE_OFFSET_MODEL_ROW0);
		gl.glVertexAttribDivisor(ATTR_INSTANCE_MODEL_ROW0, 1);

		gl.glEnableVertexAttribArray(ATTR_INSTANCE_MODEL_ROW1);
		gl.glVertexAttribPointer(ATTR_INSTANCE_MODEL_ROW1, 4, GL.GL_FLOAT, false, INSTANCE_STRIDE,
				baseByteOffset + INSTANCE_OFFSET_MODEL_ROW1);
		gl.glVertexAttribDivisor(ATTR_INSTANCE_MODEL_ROW1, 1);

		gl.glEnableVertexAttribArray(ATTR_INSTANCE_MODEL_ROW2);
		gl.glVertexAttribPointer(ATTR_INSTANCE_MODEL_ROW2, 4, GL.GL_FLOAT, false, INSTANCE_STRIDE,
				baseByteOffset + INSTANCE_OFFSET_MODEL_ROW2);
		gl.glVertexAttribDivisor(ATTR_INSTANCE_MODEL_ROW2, 1);

		gl.glEnableVertexAttribArray(ATTR_INSTANCE_COLOR_HALO);
		gl.glVertexAttribIPointer(ATTR_INSTANCE_COLOR_HALO, 4, GL.GL_UNSIGNED_INT, INSTANCE_STRIDE,
				baseByteOffset + INSTANCE_OFFSET_COLOR_HALO);
		gl.glVertexAttribDivisor(ATTR_INSTANCE_COLOR_HALO, 1);

		gl.glEnableVertexAttribArray(ATTR_INSTANCE_UV_RECT);
		gl.glVertexAttribPointer(ATTR_INSTANCE_UV_RECT, 4, GL.GL_FLOAT, false, INSTANCE_STRIDE,
				baseByteOffset + INSTANCE_OFFSET_UV_RECT);
		gl.glVertexAttribDivisor(ATTR_INSTANCE_UV_RECT, 1);
	}

	/**
	 * Configures instanced polyline segment attributes 0..4 (divisor 1) on the currently bound VAO.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param segmentVbo
	 *            VBO containing packed 64-byte polyline segment records
	 */
	public static void configurePolylineVao(final GL4 gl, final int segmentVbo) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, segmentVbo);

		gl.glEnableVertexAttribArray(ATTR_POLYLINE_PREV);
		gl.glVertexAttribPointer(ATTR_POLYLINE_PREV, 3, GL.GL_FLOAT, false, POLYLINE_STRIDE, 0L);
		gl.glVertexAttribDivisor(ATTR_POLYLINE_PREV, 1);

		gl.glEnableVertexAttribArray(ATTR_POLYLINE_POS_A);
		gl.glVertexAttribPointer(ATTR_POLYLINE_POS_A, 3, GL.GL_FLOAT, false, POLYLINE_STRIDE, 12L);
		gl.glVertexAttribDivisor(ATTR_POLYLINE_POS_A, 1);

		gl.glEnableVertexAttribArray(ATTR_POLYLINE_POS_B);
		gl.glVertexAttribPointer(ATTR_POLYLINE_POS_B, 3, GL.GL_FLOAT, false, POLYLINE_STRIDE, 24L);
		gl.glVertexAttribDivisor(ATTR_POLYLINE_POS_B, 1);

		gl.glEnableVertexAttribArray(ATTR_POLYLINE_NEXT);
		gl.glVertexAttribPointer(ATTR_POLYLINE_NEXT, 3, GL.GL_FLOAT, false, POLYLINE_STRIDE, 36L);
		gl.glVertexAttribDivisor(ATTR_POLYLINE_NEXT, 1);

		gl.glEnableVertexAttribArray(ATTR_POLYLINE_META);
		gl.glVertexAttribIPointer(ATTR_POLYLINE_META, 4, GL.GL_UNSIGNED_INT, POLYLINE_STRIDE, 48L);
		gl.glVertexAttribDivisor(ATTR_POLYLINE_META, 1);
	}

	/**
	 * Configures instanced 2D SDF quad attributes 0..2 (divisor 1) on the currently bound VAO.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param sdfVbo
	 *            VBO containing packed 48-byte SDF2D quad records
	 */
	public static void configureSdf2DVao(final GL4 gl, final int sdfVbo) {
		gl.glBindBuffer(GL.GL_ARRAY_BUFFER, sdfVbo);

		gl.glEnableVertexAttribArray(ATTR_SDF2D_CENTER_HALF_W);
		gl.glVertexAttribPointer(ATTR_SDF2D_CENTER_HALF_W, 4, GL.GL_FLOAT, false, SDF2D_STRIDE, 0L);
		gl.glVertexAttribDivisor(ATTR_SDF2D_CENTER_HALF_W, 1);

		gl.glEnableVertexAttribArray(ATTR_SDF2D_PARAMS);
		gl.glVertexAttribPointer(ATTR_SDF2D_PARAMS, 4, GL.GL_FLOAT, false, SDF2D_STRIDE, 16L);
		gl.glVertexAttribDivisor(ATTR_SDF2D_PARAMS, 1);

		gl.glEnableVertexAttribArray(ATTR_SDF2D_COLORS_PICK);
		gl.glVertexAttribIPointer(ATTR_SDF2D_COLORS_PICK, 4, GL.GL_UNSIGNED_INT, SDF2D_STRIDE, 32L);
		gl.glVertexAttribDivisor(ATTR_SDF2D_COLORS_PICK, 1);
	}
}
