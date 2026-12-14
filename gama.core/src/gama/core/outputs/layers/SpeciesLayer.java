/*******************************************************************************************************
 *
 * SpeciesLayer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.awt.geom.Rectangle2D;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IMacroAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.displays.PreparationDiagnostics;
import gama.api.ui.layers.ILayerStatement;
import one.util.streamex.StreamEx;

/**
 * Written by drogoul Modified on 23 août 2008
 */

public class SpeciesLayer extends AgentLayer {

	/** The has micro species layers. */
	final boolean hasMicroSpeciesLayers;

	/**
	 * Instantiates a new species layer.
	 *
	 * @param layer
	 *            the layer
	 */
	public SpeciesLayer(final ILayerStatement layer) {
		super(layer);
		hasMicroSpeciesLayers = getDefinition().getMicroSpeciesLayers() != null;
	}

	@Override
	public SpeciesLayerStatement getDefinition() { return (SpeciesLayerStatement) super.getDefinition(); }

	@Override
	public IList<? extends IAgent> getAgentsForMenu(final IScope scope) {
		final IMacroAgent owner = scope.getRoot();
		final IPopulation<? extends IAgent> population =
				owner == null || owner.dead() ? null : owner.getMicroPopulation(getDefinition().getSpecies());
		return population == null ? GamaListFactory.create(Types.AGENT)
				: GamaListFactory.createWithoutCasting(Types.AGENT, population);
	}

	@Override
	public String getType() { return "Species layer"; }

	@Override
	public void privateDraw(final IGraphicsScope scope, final IGraphics g) throws GamaRuntimeException {
		final boolean trackShapes = g.is2D();
		if (trackShapes) { shapes.clear(); }
		final ISpecies species = getDefinition().getSpecies();
		final IMacroAgent world = scope.getRoot();
		if (world != null && !world.dead()) {
			final IPopulation<? extends IAgent> microPop = world.getMicroPopulation(species);
			if (microPop != null) {
				IExecutable aspect = getDefinition().getAspect();
				if (aspect == null) { aspect = DEFAULT_ASPECT; }
				drawPopulation(scope, g, aspect, microPop, trackShapes);
			}
		}
	}

	private void drawPopulation(final IScope scope, final IGraphics g, final IExecutable aspect,
			final IPopulation<? extends IAgent> population, final boolean trackShapes) throws GamaRuntimeException {
		final PreparationDiagnostics diagnostics = g.getPreparationDiagnostics();
		final IAgent highlighted = scope.getGui().getHighlightedAgent();
		final IExecutable highlightedAspect =
				highlighted != null ? population.getSpecies().getAspect("highlighted") : null;
		final IAgent[] agents = population.toArray();
		for (final IAgent a : agents) {
			if (a == null || a.dead()) { continue; }
			final long start = diagnostics == null ? 0 : diagnostics.startTimer();
			final IExecutable toRun = a == highlighted && highlightedAspect != null ? highlightedAspect : aspect;
			final IExecutionResult result = scope.execute(toRun, a, null);
			if (diagnostics != null) { diagnostics.aspectFinished(start); }
			if (result != IExecutionResult.FAILED) {
				if (trackShapes && result != null && result.getValue() instanceof Rectangle2D r) { shapes.put(a, r); }
				if (hasMicroSpeciesLayers && a instanceof IMacroAgent macro) {
					for (final SpeciesLayerStatement ml : getDefinition().getMicroSpeciesLayers()) {
						if (a.dead()) { continue; }
						final IPopulation<? extends IAgent> microPop = macro.getMicroPopulation(ml.getSpecies());
						if (microPop != null && !microPop.isEmpty()) {
							IExecutable microAspect = ml.getAspect();
							if (microAspect == null) { microAspect = DEFAULT_ASPECT; }
							drawPopulation(scope, g, microAspect, microPop, trackShapes);
						}
					}
				}
			}
		}
	}

}
