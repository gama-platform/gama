/*******************************************************************************************************
 *
 * MetaPopulation.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.population;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.google.common.collect.Iterables;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IContainerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.agent.IPopulationSet;
import gama.api.kernel.species.ISpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.GamaMapFactory;
import gama.api.types.map.IMap;
import gama.api.types.matrix.IMatrix;
import gama.api.types.misc.IContainer;
import gama.api.utils.StringUtils;
import gama.api.utils.collections.Collector;
import gama.api.utils.json.IJson;
import gama.api.utils.json.IJsonValue;
import gama.api.utils.random.IRandom;
import one.util.streamex.StreamEx;

/**
 * Class MetaPopulation. A list of IPopulation, ISpecies or MetaPopulation that behaves like a list of agents (also to
 * filter them).
 *
 * @author drogoul
 * @since 8 déc. 2013
 *
 */
@SuppressWarnings ({ "rawtypes", "unchecked" })
public class MetaPopulation implements IContainer.ToGet<Integer, IAgent>, IPopulationSet {

	/** The population sets. */
	protected final List<IPopulationSet<? extends IAgent>> populationSets;

	/** The set of populations. */
	// We cache the value in case.
	protected IMap<String, IPopulation> setOfPopulations;

	/** The type. */
	protected IContainerType type = Types.LIST.of(Types.AGENT);

	/**
	 * Instantiates a new meta population.
	 */
	public MetaPopulation() {
		populationSets = new ArrayList();
	}

	/**
	 * Instantiates a new meta population.
	 *
	 * @param pops
	 *            the pops
	 */
	public MetaPopulation(final IPopulation<? extends IAgent>[] pops) {
		this();
		for (final IPopulation<? extends IAgent> pop : pops) { addPopulation(pop); }
	}

	@Override
	public IPopulation<? extends IAgent> getPopulation(final IScope scope) {
		getMapOfPopulations(scope);
		if (setOfPopulations.size() == 1) return setOfPopulations.values().iterator().next();
		return null;
	}

	@Override
	public StreamEx<IAgent> stream(final IScope scope) {
		return StreamEx.of(populationSets).flatMap(each -> each.stream(scope));
	}

	/**
	 * @param pop
	 */
	public void addPopulation(final IPopulation pop) {
		populationSets.add(pop);
	}

	/**
	 * Adds the population set.
	 *
	 * @param pop
	 *            the pop
	 */
	public void addPopulationSet(final IPopulationSet pop) {
		populationSets.add(pop);
	}

	@Override
	public IContainerType getGamlType() { return type; }

	@Override
	public boolean hasAgentList() {
		return true;
	}

	/**
	 * Method getAgents()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#getAgents()
	 */
	@Override
	public IContainer<?, ? extends IAgent> getAgents(final IScope scope) {
		final Collector.AsList<java.lang.Iterable<? extends IAgent>> result = Collector.getList();
		for (final IPopulationSet p : populationSets) { result.add(p.iterable(scope)); }
		return GamaListFactory.create(scope, Types.AGENT, Iterables.concat(result.items()));
	}

	/**
	 * Method accept()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#accept(gama.api.runtime.scope.IScope, gama.api.types.geometry.IShape,
	 *      gama.api.types.geometry.IShape)
	 */
	@Override
	public boolean accept(final IScope scope, final IShape source, final IShape a) {
		final IAgent agent = a.getAgent();
		if (agent == source.getAgent()) return false;
		return contains(scope, agent);
	}

	/**
	 * Method filter()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#filter(gama.api.runtime.scope.IScope, gama.api.types.geometry.IShape,
	 *      java.util.Collection)
	 */
	@Override
	public void filter(final IScope scope, final IShape source, final Collection<? extends IShape> results) {
		final IAgent sourceAgent = source == null ? null : source.getAgent();
		results.remove(sourceAgent);
		results.removeIf(each -> !contains(scope, each));
	}

	/**
	 * Method stringValue()
	 *
	 * @see gama.api.types.misc.IValue#stringValue(gama.api.runtime.scope.IScope)
	 */
	@Override
	public String stringValue(final IScope scope) throws GamaRuntimeException {
		return serializeToGaml(false);
	}

	/**
	 * Method copy()
	 *
	 * @see gama.api.types.misc.IValue#copy(gama.api.runtime.scope.IScope)
	 */
	@Override
	public MetaPopulation copy(final IScope scope) throws GamaRuntimeException {
		final MetaPopulation mp = new MetaPopulation();
		mp.populationSets.addAll(populationSets);
		return mp;
	}

	/**
	 * Method toGaml()
	 *
	 * @see gama.api.utils.interfaces.IGamlable#toGaml()
	 */
	@Override
	public String serializeToGaml(final boolean includingBuiltIn) {
		final StringBuilder sb = new StringBuilder(populationSets.size() * 10);
		sb.append('[');
		for (int i = 0; i < populationSets.size(); i++) {
			if (i != 0) { sb.append(','); }
			sb.append(StringUtils.toGaml(populationSets.get(i), includingBuiltIn));
		}
		sb.append(']');
		return sb.toString();

	}

	/**
	 * Method get()
	 *
	 * @see gama.api.types.misc.IContainer#get(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public IAgent get(final IScope scope, final Integer index) throws GamaRuntimeException {
		if (index == null || index < 0)
			throw GamaRuntimeException.error("List index " + index + " is out of bounds for a list of size "
					+ length(scope), scope);
		int remaining = index;
		for (final IPopulationSet<? extends IAgent> pop : populationSets) {
			final int len = pop.length(scope);
			if (remaining < len) {
				// GridPopulation.get() indexes the raw spatial matrix (including null holes); use its compacted array.
				if (pop instanceof IPopulation.Grid gp) return gp.toLivingAgentsArray()[remaining].getAgent();
				if (pop instanceof IPopulation<?> p) return p.get(scope, remaining);
				if (pop instanceof MetaPopulation mp) return mp.get(scope, remaining);
				return pop.listValue(scope, Types.NO_TYPE, false).get(scope, remaining);
			}
			remaining -= len;
		}
		throw GamaRuntimeException.error("List index " + index + " is out of bounds for a list of size "
				+ length(scope), scope);
	}

	/**
	 * Method getFromIndicesList()
	 *
	 * @see gama.api.types.misc.IContainer#getFromIndicesList(gama.api.runtime.scope.IScope, gama.api.types.list.IList)
	 */
	@Override
	public IAgent getFromIndicesList(final IScope scope, final IList indices) throws GamaRuntimeException {
		return listValue(scope, Types.NO_TYPE, false).getFromIndicesList(scope, indices);
	}

	/**
	 * Method contains()
	 *
	 * @see gama.api.types.misc.IContainer#contains(gama.api.runtime.scope.IScope, java.lang.Object)
	 */
	@Override
	public boolean contains(final IScope scope, final Object o) throws GamaRuntimeException {
		if (!(o instanceof IAgent)) return false;
		for (final IPopulationSet pop : populationSets) { if (pop.contains(scope, o)) return true; }
		return false;
	}

	@Override
	public boolean containsKey(final IScope scope, final Object o) {
		if (o instanceof final Integer i) return i > 0 && i < length(scope);
		return false;
	}

	/**
	 * Method first()
	 *
	 * @see gama.api.types.misc.IContainer#first(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IAgent firstValue(final IScope scope) throws GamaRuntimeException {
		if (populationSets.size() == 0) return null;
		return populationSets.get(0).firstValue(scope);
	}

	/**
	 * Method last()
	 *
	 * @see gama.api.types.misc.IContainer#last(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IAgent lastValue(final IScope scope) throws GamaRuntimeException {
		if (populationSets.size() == 0) return null;
		return populationSets.get(populationSets.size() - 1).lastValue(scope);
	}

	/**
	 * Method length()
	 *
	 * @see gama.api.types.misc.IContainer#length(gama.api.runtime.scope.IScope)
	 */
	@Override
	public int length(final IScope scope) {
		int result = 0;
		for (final IPopulationSet p : populationSets) { result += p.length(scope); }
		return result;
	}

	/**
	 * Method isEmpty()
	 *
	 * @see gama.api.types.misc.IContainer#isEmpty(gama.api.runtime.scope.IScope)
	 */
	@Override
	public boolean isEmpty(final IScope scope) {
		for (final IPopulationSet p : populationSets) { if (!p.isEmpty(scope)) return false; }
		return true;
	}

	/**
	 * Method reverse()
	 *
	 * @see gama.api.types.misc.IContainer#reverse(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IContainer reverse(final IScope scope) throws GamaRuntimeException {
		return listValue(scope, Types.AGENT, false).reverse(scope);
	}

	/**
	 * Method any()
	 *
	 * @see gama.api.types.misc.IContainer#any(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IAgent anyValue(final IScope scope) {
		if (populationSets.size() == 0) return null;
		final IRandom r = scope.getRandom();
		final int i = r.between(0, populationSets.size() - 1);
		return populationSets.get(i).anyValue(scope);
	}

	/**
	 * Method listValue()
	 *
	 * @see gama.api.types.misc.IContainer#listValue(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IList<? extends IAgent> listValue(final IScope scope, final IType contentsType, final boolean copy)
			throws GamaRuntimeException {
		// WARNING: Verify it is ok because no casting is made here
		return GamaListFactory.create(scope, contentsType, iterable(scope));
	}

	/**
	 * Method matrixValue()
	 *
	 * @see gama.api.types.misc.IContainer#matrixValue(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IMatrix matrixValue(final IScope scope, final IType contentsType, final boolean copy)
			throws GamaRuntimeException {
		return listValue(scope, contentsType, false).matrixValue(scope, contentsType, false);
	}

	/**
	 * Method matrixValue()
	 *
	 * @see gama.api.types.misc.IContainer#matrixValue(gama.api.runtime.scope.IScope, gama.core.metamodel.shape.GamaPoint)
	 */
	@Override
	public IMatrix matrixValue(final IScope scope, final IType contentsType, final IPoint preferredSize,
			final boolean copy) throws GamaRuntimeException {
		return listValue(scope, contentsType, false).matrixValue(scope, contentsType, preferredSize, false);
	}

	/**
	 * Method mapValue()
	 *
	 * @see gama.api.types.misc.IContainer#mapValue(gama.api.runtime.scope.IScope)
	 */
	@Override
	public IMap mapValue(final IScope scope, final IType keyType, final IType contentsType, final boolean copy)
			throws GamaRuntimeException {
		return listValue(scope, contentsType, false).mapValue(scope, keyType, contentsType, false);
	}

	/**
	 * Method iterable()
	 *
	 * @see gama.api.types.misc.IContainer#iterable(gama.api.runtime.scope.IScope)
	 */
	@Override
	public java.lang.Iterable<? extends IAgent> iterable(final IScope scope) {
		final List<java.lang.Iterable<? extends IAgent>> iterables = new java.util.ArrayList<>(populationSets.size());
		for (final IPopulationSet p : populationSets) { iterables.add(p.iterable(scope)); }
		return Iterables.concat(iterables);
	}

	/**
	 * Method getSpecies()
	 *
	 * @see gama.api.utils.interfaces.IAgentFilter#getSpecies()
	 */
	@Override
	public ISpecies getSpecies() {
		return null; // We dont know what to return here.
	}

	/**
	 * Gets the map of populations.
	 *
	 * @param scope
	 *            the scope
	 * @return the map of populations
	 */
	private Map<String, IPopulation> getMapOfPopulations(final IScope scope) {
		if (setOfPopulations == null) {
			setOfPopulations = GamaMapFactory.create();
			for (final IPopulationSet pop : populationSets) {
				if (pop instanceof MetaPopulation) {
					setOfPopulations.putAll(((MetaPopulation) pop).getMapOfPopulations(scope));
				} else {
					final Collection<? extends IPopulation> pops = pop.getPopulations(scope);
					for (final IPopulation p : pops) { setOfPopulations.put(p.getName(), p); }
				}
			}
		}
		return setOfPopulations;
	}

	/**
	 * Method getPopulations()
	 *
	 * @see gama.api.kernel.agent.IPopulationSet#getPopulations(gama.api.runtime.scope.IScope)
	 */
	@Override
	public Collection<? extends IPopulation> getPopulations(final IScope scope) {
		return getMapOfPopulations(scope).values();
	}

	@Override
	public IJsonValue serializeToJson(final IJson json) {
		return json.array(populationSets);
	}

}
