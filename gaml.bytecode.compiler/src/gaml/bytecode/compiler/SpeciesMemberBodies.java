/*******************************************************************************************************
 *
 * SpeciesMemberBodies.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import java.lang.classfile.ClassBuilder;
import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import gama.api.compilation.acceleration.CompiledSequence;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.IStatement;
import gama.api.kernel.object.IClass;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.gaml.statements.AspectStatement;
import gaml.bytecode.compiler.GamlBytecodeCompiler.InlineSequence;

/** Generation-time plan for members reached through their normal statement dispatch. Never cached globally. */
record SpeciesMemberBodies(ISpecies species, IModelSpecies model, List<AbstractStatementSequence> members) {

	/** Generated body valid only while the member's live command array is still {@code commands}. */
	record BoundBody(IStatement[] commands, CompiledSequence result) {}

	static SpeciesMemberBodies collect(final ISpecies species, final IClass runtimeModel) {
		ISpecies ancestor = species;
		while (ancestor != null && !(ancestor instanceof IModelSpecies)) { ancestor = ancestor.getMacroSpecies(); }
		if (!(ancestor instanceof IModelSpecies model) || runtimeModel != null && runtimeModel != model
				|| !BytecodeRuntime.isEnabled(species, model)) return null;
		final List<AbstractStatementSequence> members = new ArrayList<>();
		for (final var member : species.getActions()) { add(members, member); }
		for (final var member : species.getAspects()) { add(members, member); }
		for (final var member : species.getBehaviors()) {
			add(members, member);
			// Commands are extracted by the panel and executed individually by the UI, not as panel children.
			if (member instanceof IStatement.UserPanel panel && member instanceof AbstractStatementSequence sequence
					&& LoweringRules.isSpeciesBodyCandidate(sequence)) {
				for (final IStatement command : panel.getUserCommands()) { add(members, command); }
			}
		}
		return members.isEmpty() ? null : new SpeciesMemberBodies(species, model, members);
	}

	private static void add(final List<AbstractStatementSequence> members, final Object member) {
		if (member instanceof AbstractStatementSequence seq && LoweringRules.isSpeciesBodyCandidate(seq)
				&& seq.getCommands() != null && seq.getCommands().length != 0) { members.add(seq); }
	}

	void emit(final ClassBuilder builder, final ClassDesc agentClass, final ClassDesc agentBase,
			final List<Object> classData, final Map<AbstractStatementSequence, InlineSequence> emitted) {
		model.getAttributeLayout();
		for (final AbstractStatementSequence sequence : members) {
			if (emitted.containsKey(sequence)) continue;
			final InlineSequence body = GamlBytecodeCompiler.emitInlineSequence(builder, agentClass, agentBase,
					classData, "member$" + emitted.size(), sequence, species, model,
					sequence instanceof AspectStatement aspect && aspect.isDrawsOnly());
			if (body != null) { emitted.put(sequence, body); }
		}
	}

	static Map<AbstractStatementSequence, BoundBody> link(final MethodHandles.Lookup hidden,
			final Map<AbstractStatementSequence, InlineSequence> emitted) throws ReflectiveOperationException {
		if (emitted.isEmpty()) return Map.of();
		final Map<AbstractStatementSequence, BoundBody> linked = new IdentityHashMap<>();
		for (final var entry : emitted.entrySet()) {
			final InlineSequence body = entry.getValue();
			linked.put(entry.getKey(), new BoundBody(body.commands(), body.link(hidden)));
		}
		for (final AbstractStatementSequence sequence : linked.keySet()) { sequence.markSpeciesBody(); }
		return linked;
	}
}
