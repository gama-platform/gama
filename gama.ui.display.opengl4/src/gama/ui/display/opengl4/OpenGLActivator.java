/*******************************************************************************************************
 *
 * OpenGLActivator.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4;

import java.util.concurrent.FutureTask;

import org.osgi.framework.BundleContext;

import com.jogamp.opengl.GL;
import com.jogamp.opengl.GLCapabilities;
import com.jogamp.opengl.GLContext;
import com.jogamp.opengl.GLDrawableFactory;
import com.jogamp.opengl.GLOffscreenAutoDrawable;
import com.jogamp.opengl.GLProfile;

import gama.api.runtime.SystemInfo;
import gama.api.ui.displays.GraphicsInitializerRegistry;
import gama.api.utils.prefs.GamaPreferences;
import gama.dependencies.GamaBundleActivator;
import gama.dev.BANNER_CATEGORY;
import gama.dev.DEBUG;
import gama.ui.display.opengl4.gpu.GL4NativeBootstrap;
import gama.ui.shared.utils.GraphicsInitialization;

/**
 * OSGi bundle activator for {@code gama.ui.display.opengl4}.
 *
 * <p>
 * Registers the JOGL native bootstrap with {@link GraphicsInitializerRegistry} so it completes before Java2D creates a
 * view (avoiding AWT/JOGL deadlocks on macOS) and probes OpenGL 4 capabilities to populate {@link SystemInfo}.
 * </p>
 */
public class OpenGLActivator extends GamaBundleActivator {

	private static final FutureTask<Void> CAPABILITIES =
			new FutureTask<>(OpenGLActivator::gatherOpenGLProperties, null);

	/**
	 * Registers the JOGL and OpenGL 4 capability bootstrap with {@link GraphicsInitializerRegistry}.
	 *
	 * @param context
	 *            the bundle context
	 */
	@Override
	public void initialize(final BundleContext context) {
		GraphicsInitializerRegistry.register(() -> {
			// Complete before Java2D creates a view: later JOGL initialization can deadlock with AWT.
			GL4NativeBootstrap.ensureInitialized();
			GraphicsInitialization.await(CAPABILITIES);
		});
	}

	/**
	 * Ensures OpenGL 4 native initialization and capability probing have completed.
	 */
	public static void initializeCapabilities() {
		GraphicsInitialization.initialize();
		GraphicsInitialization.await(CAPABILITIES);
	}

	/**
	 * Probes an offscreen OpenGL 4 Core context to log renderer details and populate {@link SystemInfo}.
	 */
	private static void gatherOpenGLProperties() {
		GL gl = null;
		GLOffscreenAutoDrawable offscreen = null;
		String property = "Loading";
		final BANNER_CATEGORY prefix = BANNER_CATEGORY.OpenGL;
		try {
			final GLProfile profile = GL4NativeBootstrap.getProfile();
			final GLCapabilities cap = GL4NativeBootstrap.createDefaultCapabilities(false);
			offscreen = GLDrawableFactory.getFactory(profile).createOffscreenAutoDrawable(null, cap, null, 10, 10);
			offscreen.display();
			final GLContext gc = offscreen.getContext();
			gc.makeCurrent();
			gl = gc.getGL();
			DEBUG.BANNER(prefix, "Profile initialized", "version", gc.getGLVersionNumber().toString());
			final float[] fresult = { 0.0f, 0.0f };
			final int[] iresult = { 0 };

			property = "Line width range";
			gl.glGetFloatv(GL.GL_SMOOTH_LINE_WIDTH_RANGE, fresult, 0);
			if (fresult[1] > fresult[0]) {
				DEBUG.BANNER(prefix, property, "between", fresult[0] + " and " + fresult[1]);
				GamaPreferences.Displays.CORE_LINE_WIDTH.between(fresult[0], fresult[1]);
			}
			property = "Max texture size";
			gl.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, iresult, 0);
			DEBUG.BANNER(prefix, property, "value", iresult[0] + "x" + iresult[0]);
			property = "Graphics card in use";
			final String graphicsCard = gl.glGetString(GL.GL_RENDERER) + " by " + gl.glGetString(GL.GL_VENDOR)
					+ " (GL version: " + gl.glGetString(GL.GL_VERSION) + ")";
			SystemInfo.setGraphicsCard(graphicsCard);
			DEBUG.BANNER(prefix, property, "is", graphicsCard);
		} catch (final Exception e) {
			DEBUG.ERR("Unable to inspect OpenGL 4 property: " + property, e);
		} finally {
			if (gl != null && gl.getContext() != null) { gl.getContext().destroy(); }
			if (offscreen != null) { offscreen.destroy(); }
		}
	}

}
