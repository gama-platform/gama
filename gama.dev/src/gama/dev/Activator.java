/*******************************************************************************************************
 *
 * Activator.java, in gama.dev, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.dev;

import org.eclipse.osgi.framework.log.FrameworkLog;
import org.eclipse.osgi.framework.log.FrameworkLogEntry;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;

import gama.dev.logging.GamaLogFile;
import gama.dev.logging.GamaLoggingServiceProvider;

/**
 * Installs the logging facilities of GAMA: the optional log file, the bridge from SLF4J to DEBUG and the forwarding of
 * DEBUG.ERR(message, throwable) to the platform log (.metadata/.log).
 */
public class Activator implements BundleActivator {

	@Override
	public void start(final BundleContext bundleContext) throws Exception {
		GamaLogFile.install();
		GamaLoggingServiceProvider.install();
		installPlatformErrorLog(bundleContext);
	}

	@Override
	public void stop(final BundleContext bundleContext) throws Exception {
		DEBUG.PLATFORM_ERROR_LOG = null;
	}

	/**
	 * Forwards DEBUG.ERR(message, throwable) to the framework log, except when -consoleLog is used, as the framework
	 * would then echo the entries to the console where DEBUG already writes them.
	 */
	private static void installPlatformErrorLog(final BundleContext context) throws InvalidSyntaxException {
		if (Boolean.parseBoolean(context.getProperty("eclipse.consoleLog"))) return;
		final var references = context.getServiceReferences(FrameworkLog.class,
				"(" + FrameworkLog.SERVICE_PERFORMANCE + "=false)");
		final ServiceReference<FrameworkLog> reference =
				references.isEmpty() ? context.getServiceReference(FrameworkLog.class) : references.iterator().next();
		if (reference == null) return;
		final FrameworkLog log = context.getService(reference);
		if (log == null) return;
		DEBUG.PLATFORM_ERROR_LOG = (caller, message, t) -> {
			final Bundle bundle = caller == null ? null : FrameworkUtil.getBundle(caller);
			final String name = bundle == null ? context.getBundle().getSymbolicName() : bundle.getSymbolicName();
			log.log(new FrameworkLogEntry(name, FrameworkLogEntry.ERROR, 0, message, 0, t, null));
		};
	}

}
