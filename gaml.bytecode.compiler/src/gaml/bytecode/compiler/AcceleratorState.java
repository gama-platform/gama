/*******************************************************************************************************
 *
 * AcceleratorState.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import gama.api.compilation.acceleration.CompiledDelegate;
import gama.api.kernel.object.IClass;

/**
 * Compiled artefacts that this bundle attaches to one species, model or GAML class through its
 * {@link IClass#getAccelerationCache() acceleration cache}.
 *
 * <p>
 * The runtime owns the cache and clears it whenever the class is reassembled or disposed, which drops this whole
 * object (and with it the hidden classes it references). Fields are written under this object's monitor, or under
 * the owning class for the generated factory, and published through volatile writes. {@link #DECLINED} marks a
 * definitive refusal; {@code null} means "not attempted yet".
 * </p>
 */
final class AcceleratorState {

	/** Marks an artefact that was attempted and declined for this class. */
	static final Object DECLINED = new Object();

	/** Generated agent or object factory ({@code SpeciesClassGenerator.Factory} / {@code ObjectClassGenerator.Factory}). */
	volatile Object factory;

	/** Compiled batch step of a species. */
	volatile Object step;

	/** Compiled {@code schedules:}, {@code frequency:} and {@code parallel:} facets of a micro-species. */
	volatile BytecodeAccelerator.SchedulingProgram scheduling;

	/** Compiled world step of a model, bound to the exact reflex order and updatable globals it was built from. */
	volatile BytecodeAccelerator.WorldProgram world;

	/** Whether the whole model has been precompiled ahead of its first simulation. */
	volatile boolean precompiled;

	private AcceleratorState() {}

	/** Returns the state attached to {@code cls}, creating it on first use, or {@code null} if it has no cache. */
	static AcceleratorState of(final IClass cls) {
		final CompiledDelegate<Object> cache = cls == null ? null : cls.getAccelerationCache();
		if (cache == null) return null;
		if (cache.load() instanceof AcceleratorState s) return s;
		synchronized (cache) {
			if (cache.load() instanceof AcceleratorState s) return s;
			final AcceleratorState s = new AcceleratorState();
			cache.store(s);
			return s;
		}
	}

	/** Returns the existing state of {@code cls} without creating one. */
	static AcceleratorState peek(final IClass cls) {
		final CompiledDelegate<Object> cache = cls == null ? null : cls.getAccelerationCache();
		return cache != null && cache.load() instanceof AcceleratorState s ? s : null;
	}
}
