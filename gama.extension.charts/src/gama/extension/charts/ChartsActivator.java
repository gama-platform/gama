/*******************************************************************************************************
 *
 * ChartsActivator.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import org.osgi.framework.BundleContext;

import gama.dependencies.GamaBundleActivator;

/**
 * Activator of the chart extension. Registers the chart preferences, which must be available before the preferences
 * view is opened or the first chart is built.
 */
public class ChartsActivator extends GamaBundleActivator {

	@Override
	public void initialize(final BundleContext bundleContext) {
		ChartPreferences.initialize();
	}

}
