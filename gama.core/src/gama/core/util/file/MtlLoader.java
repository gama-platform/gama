/*******************************************************************************************************
 *
 * MtlLoader.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.util.file;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import gama.dev.DEBUG;

/**
 * Wavefront {@code .mtl} material library parser supporting standard Phong/diffuse directives ({@code Ka}, {@code Kd},
 * {@code Ks}, {@code Ke}, {@code Ns}, {@code d}, {@code Tr}) and texture map options ({@code map_Kd}, {@code map_Ka},
 * {@code map_d}).
 */
@SuppressWarnings ({ "rawtypes", "unchecked" })
public class MtlLoader {

	private static final Set<String> ONE_ARG_TEX_OPTIONS =
			Set.of("-blendu", "-blendv", "-cc", "-clamp", "-imfchan", "-texres", "-bm", "-boost");
	private static final Set<String> VECTOR_TEX_OPTIONS = Set.of("-o", "-s", "-t");

	/** Retained list of parsed materials for backwards compatibility. */
	protected ArrayList materials = new ArrayList<>();

	/** Exact-name lookup table avoiding regex metacharacter failures in material names. */
	private final Map<String, Mtl> byName = new LinkedHashMap<>();

	/**
	 * Parsed Wavefront material entry.
	 */
	public static class Mtl {

		/** Material identifier following {@code newmtl}. */
		public String name;

		/** Sequential index in the {@code .mtl} file. */
		public int mtlNum;

		/** Opacity / dissolve factor in {@code [0, 1]} (defaults to {@code 1.0}). */
		public float d = 1f;

		/** Specular shininess exponent ({@code Ns}). */
		public float Ns = 0f;

		/** Ambient color ({@code Ka}). */
		public float[] Ka = new float[3];

		/** Diffuse color ({@code Kd}); defaults to white so texture-only materials are not multiplied by black. */
		public float[] Kd = { 1f, 1f, 1f };

		/** Specular color ({@code Ks}). */
		public float[] Ks = new float[3];

		/** Emissive color ({@code Ke}). */
		public float[] Ke = new float[3];

		/** Diffuse texture relative path ({@code map_Kd}). */
		public String map_Kd;

		/** Ambient texture relative path ({@code map_Ka}). */
		public String map_Ka;

		/** Alpha/dissolve texture relative path ({@code map_d}). */
		public String map_d;
	}

	/**
	 * Parses a Wavefront {@code .mtl} stream.
	 *
	 * @param ref
	 *            character reader positioned at the start of the {@code .mtl} file
	 * @param pathtoimages
	 *            path to the {@code .mtl} file for diagnostic reporting
	 */
	public MtlLoader(final BufferedReader ref, final String pathtoimages) {
		loadobject(ref, pathtoimages);
	}

	/** Returns the number of materials parsed. */
	public int getSize() { return materials.size(); }

	private Mtl lookup(final String namepass) {
		return namepass == null ? null : byName.get(namepass);
	}

	/** Returns the opacity/dissolve factor {@code d} in {@code [0, 1]} (default {@code 1.0}). */
	public float getd(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.d : 1f;
	}

	/** Returns the diffuse RGB triplet {@code Kd} (or {@code {0, 0, 0}} if the material is unknown). */
	public float[] getKd(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.Kd : new float[3];
	}

	/** Returns the ambient RGB triplet {@code Ka}. */
	public float[] getKa(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.Ka : new float[3];
	}

	/** Returns the specular RGB triplet {@code Ks}. */
	public float[] getKs(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.Ks : new float[3];
	}

	/** Returns the emissive RGB triplet {@code Ke}. */
	public float[] getKe(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.Ke : new float[3];
	}

	/** Returns the specular shininess exponent {@code Ns}. */
	public float getNs(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.Ns : 0f;
	}

	/** Returns the ambient texture path ({@code map_Ka}), or {@code null}. */
	public String getMapKa(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.map_Ka : null;
	}

	/** Returns the diffuse texture path ({@code map_Kd}), or {@code null}. */
	public String getMapKd(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.map_Kd : null;
	}

	/** Returns the dissolve texture path ({@code map_d}), or {@code null}. */
	public String getMapd(final String namepass) {
		final Mtl m = lookup(namepass);
		return m != null ? m.map_d : null;
	}

	/**
	 * Returns the primary color texture path for {@code namepass}, prioritizing {@code map_Kd} ahead of
	 * {@code map_Ka} and {@code map_d} so auxiliary alpha/ambient maps never replace the diffuse texture.
	 */
	public String getPreferredTextureMap(final String namepass) {
		final Mtl m = lookup(namepass);
		if (m == null) return null;
		return m.map_Kd != null ? m.map_Kd : m.map_Ka != null ? m.map_Ka : m.map_d;
	}

	private void loadobject(final BufferedReader br, final String pathtoimages) {
		int linecounter = 0;
		Mtl current = null;
		int mtlcounter = 0;
		try {
			String rawLine;
			while ((rawLine = br.readLine()) != null) {
				linecounter++;
				String line = rawLine.trim();
				if (line.isEmpty() || line.charAt(0) == '#') continue;
				final int comment = line.indexOf('#');
				if (comment >= 0) {
					line = line.substring(0, comment).trim();
					if (line.isEmpty()) continue;
				}
				final int ws = findFirstWhitespace(line);
				final String directive = ws < 0 ? line : line.substring(0, ws);
				final String rest = ws < 0 ? "" : line.substring(ws).trim();
				if (rest.isEmpty()) continue;

				if ("newmtl".equals(directive)) {
					current = new Mtl();
					current.name = rest;
					current.mtlNum = mtlcounter++;
					materials.add(current);
					byName.put(current.name, current);
					continue;
				}
				if (current == null) continue;

				switch (directive) {
					case "Ka" -> parseRgb(rest, current.Ka);
					case "Kd" -> parseRgb(rest, current.Kd);
					case "Ks" -> parseRgb(rest, current.Ks);
					case "Ke" -> parseRgb(rest, current.Ke);
					case "Ns" -> current.Ns = parseFirstFloat(rest, current.Ns);
					case "d" -> {
						// Support optional "d -halo <factor>" syntax in Wavefront MTL spec.
						final String[] tokens = rest.split("\\s+");
						final String valTok = tokens.length >= 2 && "-halo".equals(tokens[0]) ? tokens[1] : tokens[0];
						current.d = Math.clamp(parseFloatSafe(valTok, current.d), 0f, 1f);
					}
					case "Tr" -> {
						// Tr is inverted dissolve (0.0 = opaque, 1.0 = transparent).
						final float tr = parseFirstFloat(rest, 1f - current.d);
						current.d = Math.clamp(1f - tr, 0f, 1f);
					}
					case "map_Kd" -> current.map_Kd = extractTextureMapPath(rest);
					case "map_Ka" -> current.map_Ka = extractTextureMapPath(rest);
					case "map_d" -> current.map_d = extractTextureMapPath(rest);
					default -> {
						// Ignore unsupported directives (illum, Ni, Tf, decal, disp, bump, map_Bump, Pr, Pm, etc.).
					}
				}
			}
		} catch (final IOException e) {
			DEBUG.ERR("Failed to read MTL file (" + pathtoimages + " line " + linecounter + "): " + e.getMessage());
		}
	}

	private static int findFirstWhitespace(final String s) {
		for (int i = 0; i < s.length(); i++) {
			if (Character.isWhitespace(s.charAt(i))) return i;
		}
		return -1;
	}

	private static void parseRgb(final String rest, final float[] dst) {
		final String[] tokens = rest.split("\\s+");
		if (tokens.length == 0 || "spectral".equals(tokens[0]) || "xyz".equals(tokens[0])) return;
		final float r = parseFloatSafe(tokens[0], dst[0]);
		final float g = tokens.length > 1 ? parseFloatSafe(tokens[1], r) : r;
		final float b = tokens.length > 2 ? parseFloatSafe(tokens[2], g) : r;
		dst[0] = r;
		dst[1] = g;
		dst[2] = b;
	}

	private static float parseFirstFloat(final String rest, final float fallback) {
		final int ws = findFirstWhitespace(rest);
		return parseFloatSafe(ws < 0 ? rest : rest.substring(0, ws), fallback);
	}

	private static float parseFloatSafe(final String token, final float fallback) {
		try {
			final float v = Float.parseFloat(token);
			return Float.isFinite(v) ? v : fallback;
		} catch (final NumberFormatException e) {
			return fallback;
		}
	}

	private static boolean isNumericToken(final String token) {
		try {
			Double.parseDouble(token);
			return true;
		} catch (final NumberFormatException e) {
			return false;
		}
	}

	/**
	 * Strips standard Wavefront MTL texture option flags (such as {@code -s u v w}, {@code -o u v w}, {@code -bm mult},
	 * {@code -clamp on|off}) before the filename and normalizes Windows path separators to {@code '/'}.
	 */
	static String extractTextureMapPath(final String rest) {
		final String[] tokens = rest.split("\\s+");
		int idx = 0;
		while (idx < tokens.length && tokens[idx].startsWith("-")) {
			final String opt = tokens[idx];
			if (ONE_ARG_TEX_OPTIONS.contains(opt)) {
				idx += Math.min(2, tokens.length - idx);
			} else if ("-mm".equals(opt)) {
				idx += Math.min(3, tokens.length - idx);
			} else if (VECTOR_TEX_OPTIONS.contains(opt)) {
				idx++;
				int consumed = 0;
				// Consume up to 3 numeric vector arguments while leaving at least 1 token for the filename.
				while (consumed < 3 && idx < tokens.length - 1 && isNumericToken(tokens[idx])) {
					idx++;
					consumed++;
				}
			} else {
				// Unknown flag: skip flag and one argument if another token still remains for the filename.
				idx += idx + 1 < tokens.length - 1 ? 2 : 1;
			}
		}
		if (idx >= tokens.length) return null;
		// Rejoin remaining tokens in case the relative texture path contains spaces.
		final StringBuilder sb = new StringBuilder();
		for (int i = idx; i < tokens.length; i++) {
			if (i > idx) sb.append(' ');
			sb.append(tokens[i]);
		}
		final String normalized = sb.toString().trim().replace('\\', '/');
		return normalized.isEmpty() ? null : normalized;
	}
}
