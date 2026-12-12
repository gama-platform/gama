/*******************************************************************************************************
 *
 * GamaLogFile.java, in gama.dev, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.dev.logging;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;

import gama.dev.FLAGS;

/**
 * Routes the platform output (DEBUG.*, System.out, System.err) to the console, to a log file in the workspace
 * ({@code <workspace>/.metadata/gama.log}) or to both, depending on the {@code gama.log.destination} system property
 * ({@code console}, the default, {@code file} or {@code both}).
 *
 * <ul>
 * <li>{@code console}: nothing is changed.</li>
 * <li>{@code both}: System.out and System.err are copied to the log file; DEBUG output follows them.</li>
 * <li>{@code file}: System.out and System.err are still shown on the console, as they can carry the results of
 * commands (help, headless outputs...), and copied to the log file; DEBUG output is only written to the file.</li>
 * </ul>
 *
 * Since the workspace is not known when the platform starts, the output is kept in memory (up to a limit) until
 * {@link #open(Path)} is called by the application. The previous log file is kept as {@code gama.log.1}.
 */
public final class GamaLogFile {

	/** The possible destinations of the output. */
	public enum Destination {
		CONSOLE, FILE, BOTH
	}

	/** The name of the log file, in the .metadata folder of the workspace. */
	public static final String FILE_NAME = "gama.log";

	/** The maximum number of bytes kept in memory before the log file is opened. */
	private static final int MAX_PENDING = 4 * 1024 * 1024;

	/** The original console streams. */
	private static final PrintStream CONSOLE_OUT = System.out, CONSOLE_ERR = System.err;

	/** The destination, read once from the system properties. */
	public static final Destination DESTINATION = parse(FLAGS.LOG_DESTINATION);

	/** The sink shared by all the streams writing to the log file. */
	private static final Sink SINK = new Sink();

	/** The stream writing only to the log file, used by DEBUG in the FILE destination. */
	private static PrintStream fileOnly;

	/** Whether the streams have been installed. */
	private static boolean installed;

	/** Set when the file cannot be written anymore: DEBUG then falls back to the console. */
	private static volatile boolean unavailable;

	private GamaLogFile() {}

	/**
	 * Parses the destination.
	 */
	private static Destination parse(final String value) {
		try {
			return Destination.valueOf(value.strip().toUpperCase());
		} catch (final IllegalArgumentException e) {
			CONSOLE_ERR.println("Unknown gama.log.destination '" + value + "', using 'console'");
			return Destination.CONSOLE;
		}
	}

	/**
	 * Installs the copy of System.out and System.err to the log file, unless the destination is the console only.
	 */
	public static synchronized void install() {
		if (installed || DESTINATION == Destination.CONSOLE) return;
		installed = true;
		final Charset charset = CONSOLE_OUT.charset();
		fileOnly = new PrintStream(SINK, true, charset);
		System.setOut(new PrintStream(new Tee(CONSOLE_OUT), true, charset));
		System.setErr(new PrintStream(new Tee(CONSOLE_ERR), true, CONSOLE_ERR.charset()));
		Runtime.getRuntime().addShutdownHook(new Thread(SINK::close, "GAMA log file"));
	}

	/**
	 * Opens the log file in the .metadata folder of the workspace and writes the output kept so far. Does nothing if
	 * the destination is the console only or if the file is already open.
	 *
	 * @param workspace
	 *            the root of the workspace
	 */
	public static void open(final Path workspace) {
		if (installed && workspace != null) { SINK.open(workspace.resolve(".metadata")); }
	}

	/**
	 * The stream used by DEBUG for regular messages.
	 */
	public static PrintStream out() {
		final PrintStream file = fileOnly;
		return file != null && !unavailable && DESTINATION == Destination.FILE ? file : System.out;
	}

	/**
	 * The stream used by DEBUG for error messages.
	 */
	public static PrintStream err() {
		final PrintStream file = fileOnly;
		return file != null && !unavailable && DESTINATION == Destination.FILE ? file : System.err;
	}

	/**
	 * The original standard output, never copied to the log file. Used for outputs that are the result of a command
	 * (e.g. data streamed to another process) rather than diagnostics.
	 */
	public static PrintStream console() {
		return CONSOLE_OUT;
	}

	/**
	 * Writes to a console stream and to the log file.
	 */
	private static final class Tee extends OutputStream {

		/** The console. */
		private final PrintStream console;

		Tee(final PrintStream console) {
			this.console = console;
		}

		@Override
		public void write(final int b) {
			console.write(b);
			SINK.write(b);
		}

		@Override
		public void write(final byte[] b, final int off, final int len) {
			console.write(b, off, len);
			SINK.write(b, off, len);
		}

		@Override
		public void flush() {
			console.flush();
			SINK.flush();
		}
	}

	/**
	 * Keeps the output in memory until the file is opened, then writes it to the file. Never throws: a logging failure
	 * must not affect the platform.
	 */
	private static final class Sink extends OutputStream {

		/** The output kept until the file is opened. Null once the file is opened or closed. */
		private ByteArrayOutputStream pending = new ByteArrayOutputStream();

		/** Whether some output has been discarded because the limit was reached. */
		private boolean truncated;

		/** The file. */
		private OutputStream file;

		@Override
		public synchronized void write(final int b) {
			write(new byte[] { (byte) b }, 0, 1);
		}

		@Override
		public synchronized void write(final byte[] b, final int off, final int len) {
			try {
				if (file != null) {
					file.write(b, off, len);
				} else if (pending != null) {
					if (pending.size() + len <= MAX_PENDING) {
						pending.write(b, off, len);
					} else {
						truncated = true;
					}
				}
			} catch (final IOException e) {
				fail("Unable to write to the GAMA log file", e);
			}
		}

		@Override
		public synchronized void flush() {
			try {
				if (file != null) { file.flush(); }
			} catch (final IOException e) {
				fail("Unable to write to the GAMA log file", e);
			}
		}

		synchronized void open(final Path folder) {
			if (pending == null) return;
			try {
				Files.createDirectories(folder);
				final Path path = folder.resolve(FILE_NAME);
				if (Files.exists(path)) {
					Files.move(path, folder.resolve(FILE_NAME + ".1"), StandardCopyOption.REPLACE_EXISTING);
				}
				file = Files.newOutputStream(path);
				file.write(("GAMA log opened on " + LocalDateTime.now() + "\n").getBytes(StandardCharsets.UTF_8));
				if (truncated) {
					file.write("[Part of the startup output has been discarded]\n".getBytes(StandardCharsets.UTF_8));
				}
				pending.writeTo(file);
				file.flush();
				pending = null;
			} catch (final IOException | SecurityException e) {
				fail("Unable to open the GAMA log file in " + folder, e);
			}
		}

		@Override
		public synchronized void close() {
			try {
				if (file != null) {
					file.close();
				} else if (pending != null && DESTINATION == Destination.FILE && pending.size() > 0) {
					// The file has never been opened (no workspace): do not lose the output only written to it
					pending.writeTo(CONSOLE_ERR);
					CONSOLE_ERR.flush();
				}
			} catch (final IOException e) {
				// Nothing else can be done during shutdown
			} finally {
				file = null;
				pending = null;
				unavailable = true;
			}
		}

		/**
		 * Stops writing to the file and reports the failure on the console. DEBUG output then goes to the console.
		 */
		private void fail(final String message, final Exception e) {
			if (file != null) {
				try {
					file.close();
				} catch (final IOException ignored) {}
			}
			file = null;
			CONSOLE_ERR.println(message + ": " + e);
			if (pending != null && DESTINATION == Destination.FILE) { CONSOLE_ERR.writeBytes(pending.toByteArray()); }
			pending = null;
			unavailable = true;
		}
	}

}
