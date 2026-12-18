/*******************************************************************************************************
 *
 * BytecodeCompilerActivator.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and
 * simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;

import gama.api.compilation.acceleration.ExecutionAcceleration;
import gama.dev.DEBUG;

/**
 * Activator of the bytecode compiler bundle, started by {@code GamaBundleLoader} once all language additions are
 * loaded. It always declares the bundle preferences, so that compilation can be toggled, then registers the
 * accelerator unless {@code -Dgama.bytecode=false} disables it for the whole session.
 */
public final class BytecodeCompilerActivator implements BundleActivator {

	@Override
	public void start(final BundleContext context) {
		// Reading the preference initializes the class that declares it.
		BytecodeAccelerator.COMPILATION.getValue();
		if (BytecodeRuntime.isDisabledByProperty()) {
			DEBUG.LOG("GAML bytecode compilation disabled by -Dgama.bytecode; models will be interpreted");
			return;
		}
		// TEMPORARY instrumentation (do not commit): print fallback/operator counters at JVM exit when enabled;
		// remove this block with BytecodeCounters.
		if (BytecodeCounters.isEnabled()) {
			DEBUG.LOG("GAML bytecode instrumentation enabled (-D" + BytecodeCounters.PROPERTY + "); counters print at JVM exit");
			Runtime.getRuntime().addShutdownHook(new Thread(BytecodeCounters::dump, "gaml-bytecode-counters"));
		}
		ExecutionAcceleration.register(new BytecodeAccelerator());
	}

	/**
	 * Keeps the accelerator registered: runtime elements may still hold its compiled forms, which stay valid until
	 * the platform stops.
	 */
	@Override
	public void stop(final BundleContext context) {}
}
