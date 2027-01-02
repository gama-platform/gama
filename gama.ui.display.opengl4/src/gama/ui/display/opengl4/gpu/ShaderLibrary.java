/*******************************************************************************************************
 *
 * ShaderLibrary.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2ES3;
import com.jogamp.opengl.GL4;
import com.jogamp.opengl.GLException;

/**
 * Compiles, caches, and disposes OpenGL 4.1 Core ({@code #version 410 core}) shader programs loaded from classpath
 * GLSL resources.
 *
 * <p>
 * Supports recursive {@code #include "filename.glsl"} preprocessing with cycle detection, optional preprocessor
 * {@code #define} injection immediately after the {@code #version} directive on line 1, lazy one-time uniform location
 * caching, and automatic binding of the standard {@code FrameUBO}, {@code LightsUBO}, and {@code LayerUBO} blocks at
 * link time.
 * </p>
 */
public final class ShaderLibrary {

	/** Base classpath resource prefix containing {@code #version 410 core} GLSL sources. */
	public static final String SHADER_RESOURCE_PREFIX = "/gama/ui/display/opengl4/gpu/shaders/glsl/";

	private static final String DEFAULT_VERSION_DIRECTIVE = "#version 410 core";

	/**
	 * Compiled and linked GLSL program with cached uniform locations and allocation-free setter helpers.
	 */
	public static final class Program {

		private final int id;
		private final String name;
		private final Map<String, Integer> uniformLocations = new HashMap<>();
		private final float[] mat4Scratch = new float[16];

		private Program(final int id, final String name) {
			this.id = id;
			this.name = name;
		}

		/** Returns the OpenGL program object handle. */
		public int id() { return id; }

		/** Returns the cache key / logical name of this program. */
		public String name() { return name; }

		/**
		 * Returns the cached uniform location for {@code uniformName}, querying the driver at most once per name.
		 *
		 * @param gl
		 *            current GL4 context
		 * @param uniformName
		 *            GLSL uniform name
		 * @return uniform location, or {@code -1} if absent or optimized out
		 */
		public int uniform(final GL4 gl, final String uniformName) {
			final Integer cached = uniformLocations.get(uniformName);
			if (cached != null) return cached.intValue();
			final int loc = gl.glGetUniformLocation(id, uniformName);
			uniformLocations.put(uniformName, loc);
			return loc;
		}

		/** Sets an integer uniform (or sampler unit) if active in the program. */
		public void setInt(final GL4 gl, final String uniformName, final int value) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				gl.glUniform1i(loc, value);
			}
		}

		/** Sets a float uniform if active in the program. */
		public void setFloat(final GL4 gl, final String uniformName, final float value) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				gl.glUniform1f(loc, value);
			}
		}

		/** Sets a {@code vec2} uniform if active in the program. */
		public void setVec2(final GL4 gl, final String uniformName, final float x, final float y) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				gl.glUniform2f(loc, x, y);
			}
		}

		/** Sets a {@code vec3} uniform if active in the program. */
		public void setVec3(final GL4 gl, final String uniformName, final float x, final float y, final float z) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				gl.glUniform3f(loc, x, y, z);
			}
		}

		/** Sets a {@code vec4} uniform if active in the program. */
		public void setVec4(final GL4 gl, final String uniformName, final float x, final float y, final float z,
				final float w) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				gl.glUniform4f(loc, x, y, z, w);
			}
		}

		/** Sets a {@code mat3} uniform using the reusable scratch array to avoid per-call allocation. */
		public void setMat3(final GL4 gl, final String uniformName, final Matrix3f matrix) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				matrix.get(mat4Scratch);
				gl.glUniformMatrix3fv(loc, 1, false, mat4Scratch, 0);
			}
		}

		/** Sets a {@code mat4} uniform using a reusable scratch array to avoid per-call allocation. */
		public void setMat4(final GL4 gl, final String uniformName, final Matrix4f matrix) {
			final int loc = uniform(gl, uniformName);
			if (loc >= 0) {
				matrix.get(mat4Scratch);
				gl.glUniformMatrix4fv(loc, 1, false, mat4Scratch, 0);
			}
		}
	}

	private final Map<String, Program> programs = new HashMap<>();

	/**
	 * Returns the cached program for {@code key}, or compiles and links it from {@code vertFile} and {@code fragFile}
	 * under {@link #SHADER_RESOURCE_PREFIX}.
	 *
	 * @param gl
	 *            current GL4 context
	 * @param key
	 *            unique cache key
	 * @param vertFile
	 *            vertex shader filename relative to {@link #SHADER_RESOURCE_PREFIX}
	 * @param fragFile
	 *            fragment shader filename relative to {@link #SHADER_RESOURCE_PREFIX}
	 * @return compiled and linked program
	 */
	public Program getOrLoad(final GL4 gl, final String key, final String vertFile, final String fragFile) {
		return getOrLoad(gl, key, vertFile, fragFile, (String[]) null);
	}

	/**
	 * Returns the cached program for {@code key}, or compiles and links it with optional preprocessor {@code #define}
	 * directives injected right after line 1 ({@code #version 410 core}).
	 *
	 * <p>
	 * Each entry in {@code defines} may be a bare name ({@code "INSTANCED"} -> {@code #define INSTANCED 1}), a
	 * {@code NAME=VALUE} pair ({@code "MODE=2"} -> {@code #define MODE 2}), or a full {@code #define ...} directive.
	 * </p>
	 *
	 * @param gl
	 *            current GL4 context
	 * @param key
	 *            unique cache key
	 * @param vertFile
	 *            vertex shader filename relative to {@link #SHADER_RESOURCE_PREFIX}
	 * @param fragFile
	 *            fragment shader filename relative to {@link #SHADER_RESOURCE_PREFIX}
	 * @param defines
	 *            optional preprocessor defines
	 * @return compiled and linked program
	 */
	public Program getOrLoad(final GL4 gl, final String key, final String vertFile, final String fragFile,
			final String... defines) {
		final Program existing = programs.get(key);
		if (existing != null) return existing;

		final String vertSource = preprocessResource(vertFile, defines);
		final String fragSource = preprocessResource(fragFile, defines);

		final int programId = compileAndLink(gl, key, vertFile, vertSource, fragFile, fragSource);
		bindStandardUniformBlocks(gl, programId);

		final Program program = new Program(programId, key);
		programs.put(key, program);
		return program;
	}

	/** Returns the number of cached shader programs. */
	public int getProgramCount() { return programs.size(); }

	/**
	 * Deletes all compiled shader programs and clears the cache.
	 *
	 * @param gl
	 *            current GL4 context (may be {@code null} after context loss)
	 */
	public void dispose(final GL4 gl) {
		if (gl != null) {
			for (final Program program : programs.values()) {
				gl.glDeleteProgram(program.id);
			}
		}
		programs.clear();
	}

	static String preprocessResource(final String filename, final String... defines) {
		return preprocessSource(filename, ShaderLibrary::readClasspathResource, defines);
	}

	static String preprocessSource(final String rootName, final Function<String, String> loader,
			final String... defines) {
		final String normalizedRoot = normalizeShaderPath(rootName);
		final String rootSource = loader.apply(normalizedRoot);
		if (rootSource == null) {
			throw new GLException("GLSL shader resource not found: " + SHADER_RESOURCE_PREFIX + normalizedRoot);
		}

		final String[] lines = splitLines(rootSource);
		String versionLine = DEFAULT_VERSION_DIRECTIVE;
		int bodyStart = 0;

		for (int i = 0; i < lines.length; i++) {
			final String trimmed = lines[i].trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			if (trimmed.startsWith("#version")) {
				versionLine = trimmed;
				bodyStart = i + 1;
			}
			break;
		}

		final StringBuilder out = new StringBuilder(rootSource.length() + 512);
		// OpenGL 4.1 Core requires #version to be the very first directive on line 1.
		out.append(versionLine).append('\n');

		if (defines != null) {
			for (final String define : defines) {
				if (define == null) {
					continue;
				}
				final String trimmed = define.trim();
				if (trimmed.isEmpty()) {
					continue;
				}
				if (trimmed.startsWith("#define")) {
					out.append(trimmed).append('\n');
				} else {
					final int eq = trimmed.indexOf('=');
					if (eq > 0) {
						out.append("#define ").append(trimmed.substring(0, eq).trim()).append(' ')
								.append(trimmed.substring(eq + 1).trim()).append('\n');
					} else {
						out.append("#define ").append(trimmed).append(" 1\n");
					}
				}
			}
		}

		final Deque<String> stack = new ArrayDeque<>();
		final Set<String> active = new HashSet<>();
		final Set<String> included = new HashSet<>();
		stack.push(normalizedRoot);
		active.add(normalizedRoot);
		included.add(normalizedRoot);

		appendExpandedLines(out, normalizedRoot, lines, bodyStart, loader, stack, active, included);

		active.remove(normalizedRoot);
		stack.pop();
		return out.toString();
	}

	private static void appendExpandedLines(final StringBuilder out, final String currentFile, final String[] lines,
			final int startLine, final Function<String, String> loader, final Deque<String> stack,
			final Set<String> active, final Set<String> included) {
		for (int i = startLine; i < lines.length; i++) {
			final String line = lines[i];
			final String trimmed = line.trim();

			if (trimmed.startsWith("#version")) {
				// Strip nested #version directives so included helpers remain valid under GLSL 410 core.
				continue;
			}

			final String includeTarget = parseIncludeTarget(trimmed);
			if (includeTarget != null) {
				final String resolved = resolveIncludePath(currentFile, includeTarget);
				if (active.contains(resolved)) {
					throw new GLException(
							"Circular GLSL #include detected: " + resolved + " (stack: " + stack + ")");
				}
				if (included.contains(resolved)) {
					continue;
				}
				final String includedSource = loader.apply(resolved);
				if (includedSource == null) {
					throw new GLException("GLSL #include not found: " + SHADER_RESOURCE_PREFIX + resolved
							+ " (included from " + currentFile + ")");
				}
				active.add(resolved);
				included.add(resolved);
				stack.push(resolved);
				// Avoid #line N "filename": GLSL 410 core forbids string filenames in #line (Apple driver error).
				out.append("// --- begin include: ").append(resolved).append(" ---\n");
				appendExpandedLines(out, resolved, splitLines(includedSource), 0, loader, stack, active, included);
				out.append("// --- end include: ").append(resolved).append(" ---\n");
				stack.pop();
				active.remove(resolved);
			} else {
				out.append(line).append('\n');
			}
		}
	}

	private static String parseIncludeTarget(final String trimmedLine) {
		if (!trimmedLine.startsWith("#include")) return null;
		final String rest = trimmedLine.substring("#include".length()).trim();
		if (rest.length() < 2) return null;
		final char open = rest.charAt(0);
		final char close = open == '"' ? '"' : open == '<' ? '>' : '\0';
		if (close == '\0') return null;
		final int end = rest.indexOf(close, 1);
		if (end <= 1) return null;
		return rest.substring(1, end).trim();
	}

	private static String resolveIncludePath(final String currentFile, final String target) {
		if (target.startsWith("/")) {
			throw new GLException("Absolute GLSL #include path is not allowed: " + target);
		}
		final int lastSlash = currentFile.lastIndexOf('/');
		final String baseDir = lastSlash >= 0 ? currentFile.substring(0, lastSlash + 1) : "";
		return normalizeShaderPath(baseDir + target);
	}

	private static String normalizeShaderPath(final String path) {
		final String[] segments = path.replace('\\', '/').split("/");
		final Deque<String> parts = new ArrayDeque<>();
		for (final String seg : segments) {
			if (seg.isEmpty() || ".".equals(seg)) {
				continue;
			}
			if ("..".equals(seg)) {
				if (parts.isEmpty()) {
					throw new GLException("GLSL path escapes shader root: " + path);
				}
				parts.removeLast();
			} else {
				parts.addLast(seg);
			}
		}
		return String.join("/", parts);
	}

	private static String[] splitLines(final String source) {
		return source.split("\\r?\\n", -1);
	}

	private static String readClasspathResource(final String relativePath) {
		final String resourcePath = SHADER_RESOURCE_PREFIX + relativePath;
		try (InputStream in = ShaderLibrary.class.getResourceAsStream(resourcePath)) {
			if (in == null) return null;
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new GLException("Failed to read GLSL resource: " + resourcePath, e);
		}
	}

	private static int compileAndLink(final GL4 gl, final String key, final String vertFile, final String vertSource,
			final String fragFile, final String fragSource) {
		int vertShader = 0;
		int fragShader = 0;
		int program = 0;
		int linkedProgram = 0;
		try {
			vertShader = compileShader(gl, GL2ES2.GL_VERTEX_SHADER, key + " (" + vertFile + ")", vertSource);
			fragShader = compileShader(gl, GL2ES2.GL_FRAGMENT_SHADER, key + " (" + fragFile + ")", fragSource);

			program = gl.glCreateProgram();
			gl.glAttachShader(program, vertShader);
			gl.glAttachShader(program, fragShader);
			gl.glLinkProgram(program);

			final int[] status = new int[1];
			gl.glGetProgramiv(program, GL2ES2.GL_LINK_STATUS, status, 0);
			if (status[0] == 0) {
				final String log = readProgramInfoLog(gl, program);
				throw new GLException("Failed to link GLSL program '" + key + "':\n" + log);
			}

			linkedProgram = program;
			program = 0;
			return linkedProgram;
		} finally {
			final int owner = program != 0 ? program : linkedProgram;
			if (vertShader != 0) {
				if (owner != 0) {
					gl.glDetachShader(owner, vertShader);
				}
				gl.glDeleteShader(vertShader);
			}
			if (fragShader != 0) {
				if (owner != 0) {
					gl.glDetachShader(owner, fragShader);
				}
				gl.glDeleteShader(fragShader);
			}
			if (program != 0) {
				gl.glDeleteProgram(program);
			}
		}
	}

	private static int compileShader(final GL4 gl, final int stage, final String label, final String source) {
		final int shader = gl.glCreateShader(stage);
		boolean success = false;
		try {
			final String[] lines = { source };
			// Pass null lengths so JOGL uses the null-terminated UTF-8 byte length rather than UTF-16 String.length().
			gl.glShaderSource(shader, 1, lines, null, 0);
			gl.glCompileShader(shader);

			final int[] status = new int[1];
			gl.glGetShaderiv(shader, GL2ES2.GL_COMPILE_STATUS, status, 0);
			if (status[0] == 0) {
				final String stageName = stage == GL2ES2.GL_VERTEX_SHADER ? "vertex" : "fragment";
				final String log = readShaderInfoLog(gl, shader);
				throw new GLException("Failed to compile " + stageName + " shader '" + label + "':\n" + log);
			}
			success = true;
			return shader;
		} finally {
			if (!success && shader != 0) {
				gl.glDeleteShader(shader);
			}
		}
	}

	private static String readShaderInfoLog(final GL4 gl, final int shader) {
		final int[] logLength = new int[1];
		gl.glGetShaderiv(shader, GL2ES2.GL_INFO_LOG_LENGTH, logLength, 0);
		if (logLength[0] <= 1) return "<empty log>";
		final byte[] buffer = new byte[logLength[0]];
		gl.glGetShaderInfoLog(shader, buffer.length, logLength, 0, buffer, 0);
		return new String(buffer, 0, Math.max(0, logLength[0]), StandardCharsets.UTF_8).trim();
	}

	private static String readProgramInfoLog(final GL4 gl, final int program) {
		final int[] logLength = new int[1];
		gl.glGetProgramiv(program, GL2ES2.GL_INFO_LOG_LENGTH, logLength, 0);
		if (logLength[0] <= 1) return "<empty log>";
		final byte[] buffer = new byte[logLength[0]];
		gl.glGetProgramInfoLog(program, buffer.length, logLength, 0, buffer, 0);
		return new String(buffer, 0, Math.max(0, logLength[0]), StandardCharsets.UTF_8).trim();
	}

	private static void bindStandardUniformBlocks(final GL4 gl, final int programId) {
		bindUniformBlockIfPresent(gl, programId, "FrameUBO", UniformBuffers.BINDING_FRAME);
		bindUniformBlockIfPresent(gl, programId, "LightsUBO", UniformBuffers.BINDING_LIGHTS);
		bindUniformBlockIfPresent(gl, programId, "LayerUBO", UniformBuffers.BINDING_LAYER);
	}

	private static void bindUniformBlockIfPresent(final GL4 gl, final int programId, final String blockName,
			final int bindingPoint) {
		final int blockIndex = gl.glGetUniformBlockIndex(programId, blockName);
		if (blockIndex != GL2ES3.GL_INVALID_INDEX) {
			gl.glUniformBlockBinding(programId, blockIndex, bindingPoint);
		}
	}
}
