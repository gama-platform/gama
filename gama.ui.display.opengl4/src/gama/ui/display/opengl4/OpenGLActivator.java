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

import org.osgi.framework.BundleContext;

import gama.dependencies.GamaBundleActivator;

/**
 * OSGi bundle activator for {@code gama.ui.display.opengl4}.
 */
public class OpenGLActivator extends GamaBundleActivator {

	/**
	 * Initializes the OpenGL4 bundle. Native JOGL bootstrap is performed lazily when the first canvas is created.
	 *
	 * @param context
	 *            the bundle context
	 */
	@Override
	public void initialize(final BundleContext context) {}

}
