/*******************************************************************************************************
 *
 * HeadlessJarMain.java, in gama.headless, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.headless.packaging;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Copied alone into launcher JARs. Keep this class independent of GAMA, OSGi and other bundle classes. */
public final class HeadlessJarMain {

	private HeadlessJarMain() {}

	public static void main(final String[] args) {
		try {
			System.exit(run(args));
		} catch (final Exception e) {
			System.err.println("GAMA launcher: " + e.getMessage());
			System.exit(1);
		}
	}

	private static int run(final String[] args) throws Exception {
		if (args.length < 2 || args.length % 2 != 0)
			throw new IllegalArgumentException("Usage: java -jar <trusted-launcher.jar> /path/to/installed/gama-headless.sh"
					+ " <new-run-directory> [-model Project/path/model.gaml] [-experiment name] [-until-cycle N]");
		final Path script = Path.of(args[0]);
		if (java.io.File.separatorChar != '/' || !script.isAbsolute() || !script.endsWith("gama-headless.sh")
				|| !Files.isRegularFile(script) || !Files.isExecutable(script))
			throw new IOException("Specify the absolute path of the installed executable gama-headless.sh on Unix/macOS");
		final Path jar = Path.of(HeadlessJarMain.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
		final Path run = Path.of(args[1]).toAbsolutePath().normalize();
		final var command = new ArrayList<>(List.of(script.toString(), "-ws", run.resolve("workspace").toString(),
				"-run-launcher-package", jar.toString(), "-output", run.resolve("results").toString()));
		for (int i = 2; i < args.length; i += 2) {
			if (!Set.of("-model", "-experiment", "-until-cycle").contains(args[i]) || args[i + 1].isBlank()
					|| args[i + 1].startsWith("-"))
				throw new IllegalArgumentException("Expected -model, -experiment or -until-cycle followed by a value");
			command.add(args[i]);
			command.add(args[i + 1]);
		}
		// Isolate the installed script's workspace and outputs without touching any existing directory.
		Files.createDirectory(run);
		final Process child = new ProcessBuilder(command).directory(run.toFile()).inheritIO().start();
		// A supervisor may terminate only this JVM, not the script and its simulation process group.
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			if (child.isAlive()) {
				child.descendants().forEach(ProcessHandle::destroy);
				child.destroy();
			}
		}, "Stop headless simulation"));
		return child.waitFor();
	}
}
