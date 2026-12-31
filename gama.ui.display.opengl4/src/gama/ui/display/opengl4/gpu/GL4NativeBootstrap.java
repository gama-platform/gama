/*******************************************************************************************************
 *
 * GL4NativeBootstrap.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;

import org.eclipse.core.runtime.FileLocator;

import com.jogamp.common.util.JarUtil;
import com.jogamp.opengl.GLCapabilities;
import com.jogamp.opengl.GLProfile;

import gama.dev.DEBUG;

/**
 * Thread-safe, idempotent JOGL bootstrap for the standalone OpenGL 4.1 Core backend.
 *
 * <p>
 * Installs Equinox {@link FileLocator} URL resolution for {@link JarUtil} when needed (without failing if another
 * bundle has already registered a resolver), initializes the JOGL singleton once, and caches the {@link GLProfile#GL4}
 * profile.
 * </p>
 */
public final class GL4NativeBootstrap {

	/** Default MSAA sample count when antialiasing is requested. */
	public static final int DEFAULT_NUM_SAMPLES = 8;

	private static final Object INIT_LOCK = new Object();

	private static volatile GLProfile gl4Profile;
	private static volatile boolean resolverRegistered;

	private GL4NativeBootstrap() {}

	/**
	 * Ensures JOGL native libraries and the {@link GLProfile#GL4} profile are initialized. Safe to call concurrently
	 * and repeatedly from any thread.
	 */
	public static void ensureInitialized() {
		if (gl4Profile != null && GLProfile.isInitialized()) return;
		synchronized (INIT_LOCK) {
			registerJarResolver();
			if (!GLProfile.isInitialized()) {
				GLProfile.initSingleton();
			}
			if (gl4Profile == null) {
				gl4Profile = GLProfile.get(GLProfile.GL4);
			}
		}
	}

	/**
	 * Returns whether the GL4 profile has been initialized and cached.
	 *
	 * @return {@code true} if {@link #ensureInitialized()} has completed
	 */
	public static boolean isInitialized() { return gl4Profile != null && GLProfile.isInitialized(); }

	/**
	 * Returns the cached {@link GLProfile#GL4} profile, initializing JOGL on demand if needed.
	 *
	 * @return the OpenGL 4 core profile
	 */
	public static GLProfile getProfile() {
		GLProfile profile = gl4Profile;
		if (profile == null) {
			ensureInitialized();
			profile = gl4Profile;
		}
		return profile;
	}

	/**
	 * Creates default {@link GLCapabilities} configured for an OpenGL 4.1 Core drawable.
	 *
	 * @param antialias
	 *            whether to request hardware multisampling ({@value #DEFAULT_NUM_SAMPLES}x MSAA)
	 * @return configured capabilities instance
	 */
	public static GLCapabilities createDefaultCapabilities(final boolean antialias) {
		final GLCapabilities capabilities = new GLCapabilities(getProfile());
		capabilities.setDepthBits(24);
		capabilities.setStencilBits(8);
		capabilities.setAlphaBits(8);
		capabilities.setDoubleBuffered(true);
		capabilities.setHardwareAccelerated(true);
		if (antialias) {
			capabilities.setSampleBuffers(true);
			capabilities.setNumSamples(DEFAULT_NUM_SAMPLES);
		} else {
			capabilities.setSampleBuffers(false);
			capabilities.setNumSamples(0);
		}
		return capabilities;
	}

	private static void registerJarResolver() {
		if (resolverRegistered) return;
		resolverRegistered = true;
		try {
			JarUtil.setResolver(url -> {
				try {
					final URL resolved = FileLocator.resolve(url);
					return new URI(resolved.getProtocol(), resolved.getPath(), null).toURL();
				} catch (final IOException | URISyntaxException e) {
					DEBUG.ERR("Unable to resolve OpenGL native library URL: " + url, e);
					return url;
				} catch (final LinkageError ignored) {
					// Outside Equinox, FileLocator may be unavailable; let JOGL use the original URL.
					return url;
				}
			});
		} catch (final IllegalStateException | SecurityException ignored) {
			// JarUtil.setResolver throws IllegalStateException when a resolver was already registered
			// (for instance by gama.ui.display.opengl). Keeping the existing resolver is safe.
		} catch (final LinkageError ignored) {
			// Non-OSGi fallback when JOGL/Equinox resolver hooks are unavailable.
		}
	}
}
