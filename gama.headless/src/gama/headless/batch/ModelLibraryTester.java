/*******************************************************************************************************
 *
 * ModelLibraryTester.java, in gama.headless, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.headless.batch;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

import org.eclipse.core.runtime.FileLocator;
import org.osgi.framework.Bundle;

import com.google.common.collect.Multimap;
import com.google.inject.Injector;

import gama.api.GAMA;
import gama.api.additions.GamaBundleLoader;
import gama.api.compilation.GamlCompilationError;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.utils.tests.TestState;
import gama.core.experiment.TestAgent;
import gama.core.experiment.parameters.ParametersSet;
import gama.headless.runtime.HeadlessApplication;
import gaml.compiler.validation.GamlModelBuilder;

/**
 * The Class ModelLibraryTester.
 */
public class ModelLibraryTester extends AbstractModelLibraryRunner {

	/** The INSTANCE. */
	private static ModelLibraryTester instance;

	/** The original. */
	PrintStream original;

	/** The null stream. */
	PrintStream nullStream;

	/**
	 * Instantiates a new model library tester.
	 */
	private ModelLibraryTester() {}

	@Override
	public int start() throws IOException {
		final Injector injector = HeadlessApplication.getInjector();
		final GamlModelBuilder builder = createBuilder(injector);

		original = System.out;
		nullStream = new PrintStream(new OutputStream() {
			@Override
			public void write(final int b) {
				// DO NOTHING
			}
		});
		final int[] count = { 0 };
		final int[] code = { 0 };
		final Multimap<Bundle, String> plugins = GamaBundleLoader.getPluginsWithTests();
		linkModelsLibraryToWorkspace();
		final List<URL> allURLs = new ArrayList<>();
		for (final Bundle bundle : plugins.keySet()) {
			for (final String entry : plugins.get(bundle)) {
				// Force a full extraction of the test folder tree from the (possibly jarred) bundle so that
				// non-model resources referenced by tests at runtime (e.g. data files in includes/) are
				// materialized on disk next to the models. Resolving the enclosing directory makes Equinox
				// explode the whole subtree, mirroring what the GUI does in
				// WorkspaceModelsManager.linkModelsToWorkspace(). Without this, FileLocator.toFileURL below
				// only extracts the individual test model files, leaving sibling folders like includes/ missing.
				final URL entryURL = bundle.getEntry(entry);
				if (entryURL != null) { FileLocator.toFileURL(entryURL); }
				final Enumeration<URL> urls = bundle.findEntries(entry, "*", true);
				if (urls != null) {
					while (urls.hasMoreElements()) {
						final URL url = urls.nextElement();
						if (isTest(url)) {
							final URL resolvedFileURL = FileLocator.toFileURL(url);
							allURLs.add(toWorkspaceURL(resolvedFileURL));
						}
					}
				}
			}
		}
		builder.loadURLs(allURLs);

		allURLs.forEach(u -> test(builder, count, code, u));

		System.out.println("" + count[0] + " tests executed in built-in library and plugins. " + code[0] + " failed or aborted");
		System.out.println(code[0]);
		return code[0];
	}

	/**
	 * Test.
	 *
	 * @param builder
	 *            the builder
	 * @param count
	 *            the count
	 * @param code
	 *            the code
	 * @param p
	 *            the p
	 */
	public void test(final GamlModelBuilder builder, final int[] count, final int[] code, final URL p) {
		// DEBUG.OUT(p);
		final List<GamlCompilationError> errors = new ArrayList<>();
		try {
			final IModelSpecies model = builder.compile(p, errors);
			final List<GamlCompilationError> compilationErrors =
					errors.stream().filter(GamlCompilationError::isError).toList();
			if (!compilationErrors.isEmpty()) {
				// A test model that does not compile cannot be run: it is reported and counted as aborted, so
				// that its tests do not silently disappear from the run (see #1250)
				System.out.println("----------------------------------------------------------------");
				System.out.println("aborted: " + p.getFile() + " does not compile");
				System.out.println("----------------------------------------------------------------");
				compilationErrors.forEach(e -> System.out.println("error: " + e.toString()));
				System.out.println("");
				count[0]++;
				code[0]++;
				return;
			}
			if (model == null || model.getDescription() == null) return;
			final List<String> testExpNames = model.getDescription().getExperimentNames().stream()
					.filter(e -> model.getExperiment(e).isTest()).toList();

			if (testExpNames.isEmpty()) return;
			for (final String expName : testExpNames) {
				final IExperimentSpecies exp = GAMA.addHeadlessExperiment(model, expName, new ParametersSet(), null);
				if (exp != null) {
					System.setOut(nullStream);
					final TestAgent agent = (TestAgent) exp.getAgent();
					exp.setHeadless(true);
					// exp.getController().getScheduler().resume();
					exp.getAgent().init(agent.getScope());
					exp.getAgent().step(agent.getScope());
					code[0] += agent.getSummary().countTestsWith(TestState.FAILED);
					code[0] += agent.getSummary().countTestsWith(TestState.ABORTED);
					count[0] += agent.getSummary().size();

					System.setOut(original);
					if (agent.getSummary().countTestsWith(TestState.FAILED) > 0
							|| agent.getSummary().countTestsWith(TestState.ABORTED) > 0) {

						System.out.println(agent.getSummary().toString());
					}
				}
			}
		} catch (final Exception ex) {
			// The experiment stopped before producing its summary: it is counted as aborted rather than ignored
			System.setOut(original);
			System.out.println("----------------------------------------------------------------");
			System.out.println("aborted: " + p.getFile() + " stopped on an exception");
			System.out.println("----------------------------------------------------------------");
			System.out.println("error: " + ex.getMessage());
			System.out.println("");
			count[0]++;
			code[0]++;
		}

	}

	/**
	 * Gets the single INSTANCE of ModelLibraryTester.
	 *
	 * @return single INSTANCE of ModelLibraryTester
	 */
	public static ModelLibraryTester getInstance() {
		if (instance == null) { instance = new ModelLibraryTester(); }
		return instance;
	}
}
