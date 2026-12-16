/*******************************************************************************************************
 *
 * HeadlessLauncherArchive.java, in gama.headless, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.headless.packaging;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipInputStream;

import gama.api.runtime.SystemInfo;
import gama.export.ProjectArchive;

/** One trusted launcher class and one opaque project archive; the project's files are never Java classpath entries. */
final class HeadlessLauncherArchive {

	private static final String MAIN = HeadlessJarMain.class.getName();
	private static final String CLASS = MAIN.replace('.', '/') + ".class";
	private static final String PROJECT = "META-INF/gama/project.gamp";
	private static final int MAX_PROJECT = 64 * 1024 * 1024;
	private static final int MAX_HEADER = 64 * 1024;

	private HeadlessLauncherArchive() {}

	static void write(final Path source, final Path output) throws IOException {
		if (!ProjectArchive.isProjectArchive(source) || !Files.isRegularFile(source))
			throw new IOException("Expected an existing .gamp project archive");
		if (output.getFileName() == null || !output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")
				|| Files.exists(output))
			throw new IOException("Choose a new .jar destination");
		final Path staging = Files.createTempDirectory(output.getParent(), ".gama-launcher-");
		try {
			// Inspect the exact snapshot that will be written, even if the original is replaced during export.
			final Path project = staging.resolve("project.gamp");
			try (var in = Files.newInputStream(source); var out = Files.newOutputStream(project)) {
				copy(in, out, MAX_PROJECT);
			}
			check(project);
			final var manifest = new Manifest();
			manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
			manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, MAIN);
			final Path jar = staging.resolve("launcher.jar");
			try (var out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
				out.putNextEntry(new JarEntry(CLASS));
				try (var in = HeadlessJarMain.class.getResourceAsStream("/" + CLASS)) {
					if (in == null) throw new IOException("Missing launcher class in the installed headless bundle");
					copy(in, out, MAX_HEADER);
				}
				out.closeEntry();
				out.putNextEntry(new JarEntry(PROJECT));
				Files.copy(project, out);
				out.closeEntry();
			}
			Files.move(jar, output);
		} finally {
			ProjectArchive.delete(staging);
		}
	}

	/** Read as data, not via a class loader; never use an entry name to construct an output path. */
	static Path read(final Path jar, final Path ownedDirectory) throws IOException {
		if (Files.size(jar) > MAX_PROJECT + 4L * MAX_HEADER) throw new IOException("Launcher JAR exceeds size limit");
		final Path project = ownedDirectory.resolve("project.gamp");
		try (var in = new ZipInputStream(Files.newInputStream(jar))) {
			for (final String expected : new String[] { "META-INF/MANIFEST.MF", CLASS, PROJECT }) {
				final var entry = in.getNextEntry();
				if (entry == null || !expected.equals(entry.getName())) throw new IOException("Unexpected launcher JAR layout");
				if (PROJECT.equals(expected)) {
					try (var out = Files.newOutputStream(project)) { copy(in, out, MAX_PROJECT); }
				} else {
					copy(in, OutputStream.nullOutputStream(), MAX_HEADER);
				}
			}
			if (in.getNextEntry() != null) throw new IOException("Unexpected additional launcher JAR entry");
		}
		check(project);
		return project;
	}

	private static void check(final Path project) throws IOException {
		final var info = ProjectArchive.inspect(project);
		if (!SystemInfo.VERSION_NUMBER.equals(info.runtime()))
			throw new IOException("This project requires matching GAMA " + info.runtime() + "; host: " + SystemInfo.VERSION_NUMBER);
		if (!info.linksResolved() || !info.warnings().isEmpty())
			throw new IOException("Resolve external project links and archive dependency warnings before export: " + info.warnings());
		if (info.plugins().stream().anyMatch(plugin -> !plugin.artifact().isEmpty()))
			throw new IOException("Launcher JARs require host-installed plugins; export .gamp without -include-plugins");
	}

	private static void copy(final InputStream in, final OutputStream out, final int limit) throws IOException {
		final byte[] buffer = new byte[16384];
		int remaining = limit;
		for (int n; (n = in.read(buffer)) != -1;) {
			if (n > remaining) throw new IOException("Launcher payload exceeds its size limit");
			out.write(buffer, 0, n);
			remaining -= n;
		}
	}
}
