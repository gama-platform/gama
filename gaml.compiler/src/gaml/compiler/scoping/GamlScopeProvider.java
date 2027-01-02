/*******************************************************************************************************
 *
 * GamlScopeProvider.java, in gaml.compiler.gaml, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gaml.compiler.scoping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.xtext.EcoreUtil2;
import org.eclipse.xtext.naming.IQualifiedNameProvider;
import org.eclipse.xtext.naming.QualifiedName;
import org.eclipse.xtext.nodemodel.ILeafNode;
import org.eclipse.xtext.nodemodel.util.NodeModelUtils;
import org.eclipse.xtext.resource.EObjectDescription;
import org.eclipse.xtext.resource.IEObjectDescription;
import org.eclipse.xtext.resource.ISelectable;
import org.eclipse.xtext.scoping.IScope;
import org.eclipse.xtext.scoping.Scopes;
import org.eclipse.xtext.scoping.impl.SimpleScope;

import com.google.common.collect.Iterables;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.google.inject.Inject;

import gama.annotations.constants.IKeyword;
import gaml.compiler.EGaml;
import gaml.compiler.prototypes.OperatorArtefact;
import gaml.compiler.gaml.Access;
import gaml.compiler.gaml.ActionRef;
import gaml.compiler.gaml.ArgumentDefinition;
import gaml.compiler.gaml.BinaryOperator;
import gaml.compiler.gaml.Block;
import gaml.compiler.gaml.Expression;
import gaml.compiler.gaml.ExpressionList;
import gaml.compiler.gaml.Facet;
import gaml.compiler.gaml.Function;
import gaml.compiler.gaml.GamlPackage;
import gaml.compiler.gaml.Model;
import gaml.compiler.gaml.ReservedLiteral;
import gaml.compiler.gaml.S_Callable;
import gaml.compiler.gaml.S_Definition;
import gaml.compiler.gaml.S_Do;
import gaml.compiler.gaml.S_Experiment;
import gaml.compiler.gaml.S_Global;
import gaml.compiler.gaml.S_Loop;
import gaml.compiler.gaml.S_Method;
import gaml.compiler.gaml.S_Reflex;
import gaml.compiler.gaml.S_Species;
import gaml.compiler.gaml.SkillRef;
import gaml.compiler.gaml.StandaloneExperiment;
import gaml.compiler.gaml.Statement;
import gaml.compiler.gaml.TypeDefinition;
import gaml.compiler.gaml.TypeInfo;
import gaml.compiler.gaml.TypeRef;
import gaml.compiler.gaml.VarDefinition;
import gaml.compiler.gaml.VariableRef;

/**
 * This class contains custom scoping description.
 *
 * see : http://www.eclipse.org/Xtext/documentation/latest/xtext.html#scoping on how and when to use it
 *
 */
// @Singleton
public class GamlScopeProvider extends org.eclipse.xtext.scoping.impl.SimpleLocalScopeProvider {

	@Inject private BuiltinGlobalScopeProvider builtinScopeProvider;

	/**
	 * The Class GamlMultimapBasedSelectable.
	 */
	private class GamlMultimapBasedSelectable implements ISelectable {
		
		/** The descriptions. */
		List<IEObjectDescription> descriptions;
		
		/** The name to objects. */
		private Multimap<QualifiedName, IEObjectDescription> nameToObjects;

		@Override
		public boolean isEmpty() {
			return descriptions == null;
		}

		@Override
		public Iterable<IEObjectDescription> getExportedObjectsByType(final EClass type) {
			if (descriptions == null) { return Collections.emptyList(); }
			return Iterables.filter(descriptions, input -> EcoreUtil2.isAssignableFrom(type, input.getEClass()));
		}

		@Override
		public Iterable<IEObjectDescription> getExportedObjectsByObject(final EObject object) {
			if (descriptions == null) { return Collections.emptyList(); }
			final URI uri = EcoreUtil2.getPlatformResourceOrNormalizedURI(object);
			return Iterables.filter(descriptions, input -> 
				input.getEObjectOrProxy() == object || uri.equals(input.getEObjectURI())
			);
		}

		@Override
		public Iterable<IEObjectDescription> getExportedObjects(final EClass type, final QualifiedName name,
				final boolean ignoreCase) {
			if (nameToObjects == null) { return Collections.emptyList(); }
			if (!nameToObjects.containsKey(name)) { return Collections.emptyList(); }

			final List<IEObjectDescription> result = new ArrayList<>();
			for (final IEObjectDescription desc : nameToObjects.get(name)) {
				if (EcoreUtil2.isAssignableFrom(type, desc.getEClass())) { result.add(desc); }
			}
			return result;
		}

		@Override
		public Iterable<IEObjectDescription> getExportedObjects() {
			return descriptions == null ? Collections.emptyList() : descriptions;
		}

		/**
		 * Adds the.
		 *
		 * @param name the name
		 * @param e the e
		 */
		private void add(final QualifiedName name, final EObjectDescription e) {
			if (descriptions == null) {
				descriptions = new ArrayList<>(32);
				nameToObjects = LinkedHashMultimap.create(32, 2);
			}
			descriptions.add(e);
			nameToObjects.put(name, e);
		}

	}

	@Override
	public IScope getScope(final EObject context, final EReference reference) {
		IScope scope = super.getScope(context, reference);
		if (context == null || !isLocallyScoped(reference)) return scope;

		final Expression receiver = memberAccessReceiver(context);
		if (receiver != null) {
			// Keep outer scope as fallback so linking still resolves reopened species,
			// subtypes, imported global members, and dynamically typed receivers.
			final IScope memberScope = scopeForReceiver(receiver, reference, scope);
			if (memberScope != null) return memberScope;
		}

		final List<EObject> containers = new ArrayList<>();
		for (EObject current = context; current != null; current = current.eContainer()) { containers.add(current); }

		final boolean inheritanceFacet = isInheritanceFacet(context);
		for (int i = containers.size() - 1; i >= 0; i--) {
			final EObject current = containers.get(i);
			if (!inheritanceFacet && current instanceof S_Species species) {
				final List<S_Species> inheritedSpecies = new ArrayList<>();
				final Set<S_Species> visitedSpecies = Collections.newSetFromMap(new IdentityHashMap<>());
				collectInheritedSpecies(species, inheritedSpecies, visitedSpecies);
				for (final S_Species inherited : inheritedSpecies) {
					if (inherited.getBlock() != null) {
						scope = scopeForBlock(inherited.getBlock(), reference, scope);
					}
				}
			}
			if (reference == GamlPackage.Literals.VARIABLE_REF__REF && current instanceof S_Callable callable
					&& !callable.getArgs().isEmpty()) {
				scope = Scopes.scopeFor(callable.getArgs(), scope);
			}
			if (reference == GamlPackage.Literals.VARIABLE_REF__REF && current instanceof S_Loop loop
					&& loop.getName() != null) {
				scope = Scopes.scopeFor(List.of(loop), scope);
			}
			if (!inheritanceFacet && current instanceof Statement stmt && isTargetSwitchStatement(stmt)
					&& stmt.getBlock() != null && isContainedIn(context, stmt.getBlock())) {
				final S_Species targetSpecies = targetSpeciesOf(stmt);
				if (targetSpecies != null) {
					scope = scopeForSpeciesDeclaredMembers(targetSpecies, reference, scope);
				}
			}
			if (current instanceof Block block) {
				scope = scopeForBlock(block, reference, scope);
			}
		}

		if (reference == GamlPackage.Literals.VARIABLE_REF__REF && isAspectFacet(context)) {
			scope = scopeForSpeciesAspects(context, scope);
		}
		return scope;
	}

	/**
	 * Returns the receiver expression only when {@code context} is the member identifier of a dot access
	 * ({@code receiver.member}, {@code receiver.method(...)}, or {@code receiver.action(...);}), not an argument or
	 * nested expression inside a method call.
	 */
	private Expression memberAccessReceiver(final EObject context) {
		if (context == null) return null;
		final EObject container = context.eContainer();
		if (container instanceof Access access && ".".equals(access.getOp()) && access.getRight() == context) {
			return access.getLeft();
		}
		if (container instanceof Function function && function.getLeft() == context) {
			final EObject parent = function.eContainer();
			if (parent instanceof Access access && ".".equals(access.getOp()) && access.getRight() == function) {
				return access.getLeft();
			}
			if (parent instanceof S_Do call && ".".equals(call.getKey()) && call.getExpr() == function
					&& call.getTarget() != null) {
				return call.getTarget();
			}
		}
		return null;
	}

	private boolean isContainedIn(final EObject object, final EObject ancestor) {
		for (EObject current = object; current != null; current = current.eContainer()) {
			if (current == ancestor) return true;
		}
		return false;
	}

	private IScope scopeForReceiver(final Expression receiver, final EReference reference, final IScope fallback) {
		if (receiver instanceof ReservedLiteral literal) {
			final String keyword = literal.getOp();
			final S_Species species = enclosingSpecies(receiver);
			if ("self".equals(keyword)) return scopeForSelfMembers(receiver, reference, fallback);
			if ("super".equals(keyword) && species != null) {
				return scopeForParentMembers(species, reference, fallback);
			}
			if ("each".equals(keyword)) {
				final S_Species iterSpecies = enclosingIteratorSpecies(receiver);
				if (iterSpecies != null) return scopeForSpeciesMembers(iterSpecies, reference, fallback);
				return fallback == IScope.NULLSCOPE ? null : fallback;
			}
		}

		final S_Species sourceSpecies = sourceSpeciesOf(receiver);
		if (sourceSpecies != null) { return scopeForSpeciesMembers(sourceSpecies, reference, fallback); }

		final String speciesName = speciesNameOf(receiver);
		if (speciesName != null) { return scopeForBuiltInSpecies(speciesName, reference, fallback); }
		return null;
	}

	/** Resolves receiver members from source declarations and platform metadata, even in an incomplete model. */
	public IScope getMemberCompletionScope(final EObject context, final Expression receiver, final String receiverName,
			final EReference reference, final int offset) {
		if ("self".equals(receiverName)) {
			final IScope scope = scopeForSelfMembers(context, reference, IScope.NULLSCOPE);
			return scope == null ? IScope.NULLSCOPE : scope;
		}
		if ("super".equals(receiverName)) {
			final S_Species species = enclosingSpecies(context);
			return species == null ? IScope.NULLSCOPE : scopeForParentMembers(species, reference, IScope.NULLSCOPE);
		}
		if (receiver != null) {
			final IScope scope = scopeForReceiver(receiver, reference, IScope.NULLSCOPE);
			if (scope != null) return scope;
			if (!(receiver instanceof VariableRef)) return IScope.NULLSCOPE;
		}
		if (receiverName == null) return IScope.NULLSCOPE;
		final IEObjectDescription candidate = getCompletionScope(context, GamlPackage.Literals.VARIABLE_REF__REF, offset)
				.getSingleElement(QualifiedName.create(receiverName));
		if (candidate != null) {
			final EObject target = EcoreUtil.resolve(candidate.getEObjectOrProxy(), context);
			final Expression typeExpr = target instanceof S_Definition definition ? definition.getTkey()
					: target instanceof ArgumentDefinition arg ? arg.getType() : null;
			if (typeExpr != null) {
				final S_Species species = sourceSpeciesOf(typeExpr);
				if (species != null) return scopeForSpeciesMembers(species, reference, IScope.NULLSCOPE);
				final String type = speciesNameOf(typeExpr);
				if (type != null) return scopeForBuiltInSpecies(type, reference, IScope.NULLSCOPE);
			}
		}
		return IScope.NULLSCOPE;
	}

	/** Keeps completion lexically scoped; local declarations are visible only after their declaration ends. */
	public IScope getCompletionScope(final EObject context, final EReference reference, final int offset) {
		if (context == null) return IScope.NULLSCOPE;
		if (isInheritanceFacet(context) || isAspectFacet(context)) return getScope(context, reference);
		final boolean actionName = isActionNameContext(context, offset);
		if (actionName && reference == GamlPackage.Literals.VARIABLE_REF__REF) {
			return getCompletionScope(context, GamlPackage.Literals.ACTION_REF__REF, offset);
		}
		IScope scope = actionName ? IScope.NULLSCOPE
				: builtinScopeProvider.getExpressionScope(reference == GamlPackage.Literals.ACTION_REF__REF);
		final List<EObject> globals = new ArrayList<>();
		for (final IEObjectDescription description : super.getScope(context, reference).getAllElements()) {
			final EObject definition = EcoreUtil.resolve(description.getEObjectOrProxy(), context);
			if (definition.eContainer() instanceof Block block && block.eContainer() instanceof S_Global
					&& isCompletionDeclaration(definition, reference)) {
				globals.add(definition);
			} else if (definition instanceof S_Species && enclosingSpecies(definition.eContainer()) == null
					&& reference == GamlPackage.Literals.VARIABLE_REF__REF) {
				globals.add(definition);
			}
		}
		scope = Scopes.scopeFor(globals, scope);
		final IScope selfMembers = scopeForSelfMembers(context, reference, IScope.NULLSCOPE);
		if (selfMembers != null) {
			final List<IEObjectDescription> members = new ArrayList<>();
			selfMembers.getAllElements().forEach(members::add);
			scope = new SimpleScope(scope, members);
		}
		final List<EObject> containers = new ArrayList<>();
		for (EObject current = context; current != null; current = current.eContainer()) { containers.add(current); }
		for (int i = containers.size() - 1; i >= 0; i--) {
			final EObject current = containers.get(i);
			if (reference == GamlPackage.Literals.VARIABLE_REF__REF && current instanceof S_Callable callable
					&& !declarationEndsBefore(callable, offset)) {
				scope = Scopes.scopeFor(callable.getArgs(), scope);
			}
			if (reference == GamlPackage.Literals.VARIABLE_REF__REF && current instanceof S_Loop loop
					&& loop.getName() != null && !declarationEndsBefore(loop, offset)) {
				scope = Scopes.scopeFor(List.of(loop), scope);
			}
			if (current instanceof Block block && blockOpenAt(block, offset)
					&& !(block.eContainer() instanceof S_Species)
					&& !(block.eContainer() instanceof S_Global) && !(block.eContainer() instanceof Model)) {
				final List<EObject> locals = new ArrayList<>();
				for (final Statement statement : block.getStatements()) {
					if (isCompletionDeclaration(statement, reference) && declarationEndsBefore(statement, offset)) {
						locals.add(statement);
					}
				}
				scope = Scopes.scopeFor(locals, scope);
			}
		}
		return scope;
	}

	private boolean declarationEndsBefore(final Statement statement, final int offset) {
		final var node = NodeModelUtils.findActualNodeFor(statement);
		if (node == null) return false;
		ILeafNode last = null;
		for (final var leaf : node.getLeafNodes()) {
			if (!leaf.isHidden()) last = leaf;
		}
		if (last == null || last.getEndOffset() > offset) return false;
		if (statement.getBlock() != null) {
			return "}".equals(last.getText())
					&& last.getParent() == NodeModelUtils.findActualNodeFor(statement.getBlock());
		}
		return ";".equals(last.getText());
	}

	private boolean blockOpenAt(final Block block, final int offset) {
		final var node = NodeModelUtils.findActualNodeFor(block);
		if (node == null || node.getOffset() > offset) return false;
		for (final var leaf : node.getLeafNodes()) {
			if (!leaf.isHidden() && "}".equals(leaf.getText()) && leaf.getOffset() < offset) {
				// Only the block's own closing brace ends its scope, not those of nested statements.
				if (leaf.getParent() == node) return false;
			}
		}
		return true;
	}

	private boolean isActionNameContext(final EObject context, final int offset) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			if (current instanceof Facet facet) {
				final String key = EGaml.getInstance().getKeyOf(facet);
				return IKeyword.ACTION.equals(key) || IKeyword.ON_CHANGE.equals(key);
			}
			if (current instanceof S_Do statement) {
				if (declarationEndsBefore(statement, offset)) return false;
				final Expression expression = statement.getExpr();
				return expression == null || expression instanceof VariableRef && isContainedIn(context, expression)
						|| expression instanceof Function function && isContainedIn(context, function.getLeft());
			}
		}
		return false;
	}

	private boolean isCompletionDeclaration(final EObject definition, final EReference reference) {
		if (reference == GamlPackage.Literals.ACTION_REF__REF) {
			return definition instanceof S_Callable callable && callable.getName() != null;
		}
		return definition instanceof S_Definition variable && !(variable instanceof S_Callable)
				&& variable.getName() != null
				|| definition instanceof S_Species species && species.getName() != null;
	}

	private IScope scopeForParentMembers(final S_Species species, final EReference reference, final IScope parent) {
		for (final Facet facet : species.getFacets()) {
			if (!IKeyword.PARENT.equals(EGaml.getInstance().getKeyOf(facet)) || facet.getExpr() == null) continue;
			final List<VariableRef> references = new ArrayList<>();
			if (facet.getExpr() instanceof VariableRef variableRef) { references.add(variableRef); }
			final Iterator<EObject> contents = EcoreUtil2.getAllContents(facet.getExpr(), true);
			while (contents.hasNext()) {
				if (contents.next() instanceof VariableRef variableRef) { references.add(variableRef); }
			}
			for (final VariableRef variableRef : references) {
				if (variableRef.getRef() instanceof S_Species parentSpecies) {
					return scopeForSpeciesMembers(parentSpecies, reference, parent);
				}
				final String parentName = variableRef.getRef() == null ? null : variableRef.getRef().getName();
				if (parentName != null) { return scopeForBuiltInSpecies(parentName, reference, parent); }
			}
		}
		return scopeForBuiltInSpecies("agent", reference, parent);
	}

	private S_Species sourceSpeciesOf(final Expression expression) {
		return sourceSpeciesOf(expression, Collections.newSetFromMap(new IdentityHashMap<>()));
	}

	private S_Species sourceSpeciesOf(final Expression expression, final Set<EObject> visited) {
		if (expression == null || !visited.add(expression)) return null;
		if (expression instanceof ExpressionList list && list.getExprs().size() == 1) {
			return sourceSpeciesOf(list.getExprs().get(0), visited);
		}
		if (expression instanceof VariableRef reference) {
			final VarDefinition ref = reference.getRef();
			if (ref == null || ref.eIsProxy() || !visited.add(ref)) return null;
			if (ref instanceof S_Species species) return species;
			if (ref instanceof S_Definition definition) return sourceSpeciesOf(definition.getTkey(), visited);
			if (ref instanceof ArgumentDefinition arg) return sourceSpeciesOf(arg.getType(), visited);
			if (ref instanceof S_Loop loop) return loopElementSpecies(loop, visited);
		}
		if (expression instanceof TypeRef reference && reference.getRef() instanceof S_Species species) {
			return species;
		}
		if (expression instanceof Function function && function.getLeft() instanceof ActionRef actionRef) {
			final EObject target = actionRef.getRef();
			if (target != null && !target.eIsProxy() && visited.add(target)) {
				if (target instanceof S_Species species) return species;
				if (target instanceof S_Method method) return sourceSpeciesOf(method.getTkey(), visited);
			}
		}
		if (expression instanceof Access access) {
			if (".".equals(access.getOp())) return sourceSpeciesOf(access.getRight(), visited);
			if ("[".equals(access.getOp())) return elementSpeciesOf(access.getLeft(), visited);
		}
		if (expression instanceof BinaryOperator binary && IKeyword.AS.equals(binary.getOp())) {
			return sourceSpeciesOf(binary.getRight(), visited);
		}
		return null;
	}

	private S_Species loopElementSpecies(final S_Loop loop, final Set<EObject> visited) {
		for (final Facet facet : loop.getFacets()) {
			if (IKeyword.OVER.equals(EGaml.getInstance().getKeyOf(facet))) {
				return elementSpeciesOf(facet.getExpr(), visited);
			}
		}
		return null;
	}

	private S_Species elementSpeciesOf(final Expression expression, final Set<EObject> visited) {
		if (expression == null || !visited.add(expression)) return null;
		if (expression instanceof ExpressionList list && list.getExprs().size() == 1) {
			return elementSpeciesOf(list.getExprs().get(0), visited);
		}
		if (expression instanceof VariableRef reference) {
			final VarDefinition ref = reference.getRef();
			if (ref == null || ref.eIsProxy() || !visited.add(ref)) return null;
			if (ref instanceof S_Species species) return species;
			if (ref instanceof S_Definition definition) return elementSpeciesOfType(definition.getTkey(), visited);
			if (ref instanceof ArgumentDefinition arg) return elementSpeciesOfType(arg.getType(), visited);
		}
		if (expression instanceof Function function && function.getLeft() instanceof ActionRef actionRef) {
			final EObject target = actionRef.getRef();
			if (target != null && !target.eIsProxy() && visited.add(target)) {
				if (target instanceof S_Species species) return species;
				if (target instanceof S_Method method) return elementSpeciesOfType(method.getTkey(), visited);
			}
		}
		if (expression instanceof Access access && ".".equals(access.getOp())) {
			return elementSpeciesOf(access.getRight(), visited);
		}
		if (expression instanceof BinaryOperator binary) {
			final String op = binary.getOp();
			if ("of_species".equals(op) || "of_generic_species".equals(op)) {
				return sourceSpeciesOf(binary.getRight(), visited);
			}
			if ("where".equals(op) || "select".equals(op) || "sort_by".equals(op) || "among".equals(op)
					|| "first_with".equals(op) || "last_with".equals(op)) {
				return elementSpeciesOf(binary.getLeft(), visited);
			}
		}
		return null;
	}

	private S_Species elementSpeciesOfType(final Expression typeExpr, final Set<EObject> visited) {
		if (typeExpr instanceof TypeRef typeRef) {
			if (typeRef.getRef() instanceof S_Species species) return species;
			final TypeInfo param = typeRef.getParameter();
			if (param != null) {
				if (param.getSecond() != null) return sourceSpeciesOf(param.getSecond(), visited);
				if (param.getFirst() != null) return sourceSpeciesOf(param.getFirst(), visited);
			}
		}
		return null;
	}

	private boolean isTargetSwitchStatement(final Statement stmt) {
		final String key = stmt.getKey();
		return IKeyword.ASK.equals(key) || IKeyword.CREATE.equals(key);
	}

	private S_Species targetSpeciesOf(final Statement stmt) {
		final Set<EObject> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		if (stmt.getExpr() != null) {
			final S_Species direct = sourceSpeciesOf(stmt.getExpr(), visited);
			if (direct != null) return direct;
			final S_Species elem = elementSpeciesOf(stmt.getExpr(), Collections.newSetFromMap(new IdentityHashMap<>()));
			if (elem != null) return elem;
		}
		for (final Facet facet : stmt.getFacets()) {
			final String key = EGaml.getInstance().getKeyOf(facet);
			if (IKeyword.SPECIES.equals(key) || IKeyword.TARGET.equals(key)) {
				final S_Species sp = sourceSpeciesOf(facet.getExpr());
				if (sp != null) return sp;
			}
		}
		return null;
	}

	private S_Species enclosingIteratorSpecies(final EObject context) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			// Only infer `each`'s species from actual iterator operators, not arbitrary binary operators like `contains`.
			if (current instanceof BinaryOperator binary && OperatorArtefact.isIterator(binary.getOp())
					&& isContainedIn(context, binary.getRight())) {
				final S_Species elem =
						elementSpeciesOf(binary.getLeft(), Collections.newSetFromMap(new IdentityHashMap<>()));
				if (elem != null) return elem;
			}
		}
		return null;
	}

	private String speciesNameOf(final Expression expression) {
		if (expression instanceof ExpressionList list && list.getExprs().size() == 1) {
			return speciesNameOf(list.getExprs().get(0));
		}
		if (expression instanceof VariableRef reference) {
			final VarDefinition ref = reference.getRef();
			if (ref instanceof S_Definition definition) return speciesNameOf(definition.getTkey());
			if (ref instanceof ArgumentDefinition arg) return speciesNameOf(arg.getType());
			// Only treat actual type references (not arbitrary local/loop variable names) as built-in species names.
			if (ref instanceof TypeDefinition type) return type.getName();
			return null;
		}
		if (expression instanceof TypeRef reference) {
			final TypeDefinition type = reference.getRef();
			return type == null ? null : type.getName();
		}
		if (expression instanceof Access access && ".".equals(access.getOp())) {
			return speciesNameOf(access.getRight());
		}
		return null;
	}

	private IScope scopeForSpeciesMembers(final S_Species species, final EReference reference, final IScope parent) {
		final List<S_Species> hierarchy = new ArrayList<>();
		final Set<S_Species> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		collectInheritedSpecies(species, hierarchy, visited);
		hierarchy.add(species);

		IScope scope = parent;
		for (final S_Species type : hierarchy) {
			scope = scopeForBuiltInParent(type, reference, scope);
			scope = scopeForSkills(type, reference, scope);
		}
		for (final S_Species type : hierarchy) {
			scope = scopeForDeclaredMembers(type.getBlock(), reference, scope);
		}
		return scope;
	}

	private IScope scopeForSpeciesDeclaredMembers(final S_Species species, final EReference reference,
			final IScope parent) {
		final List<S_Species> hierarchy = new ArrayList<>();
		final Set<S_Species> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		collectInheritedSpecies(species, hierarchy, visited);
		hierarchy.add(species);

		IScope scope = parent;
		for (final S_Species type : hierarchy) {
			if (type.getBlock() != null) { scope = scopeForBlock(type.getBlock(), reference, scope); }
		}
		return scope;
	}

	private IScope scopeForSelfMembers(final EObject context, final EReference reference, final IScope parent) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			if (current instanceof Statement stmt && isTargetSwitchStatement(stmt) && stmt.getBlock() != null
					&& isContainedIn(context, stmt.getBlock())) {
				final S_Species target = targetSpeciesOf(stmt);
				if (target != null) return scopeForSpeciesMembers(target, reference, parent);
				// Inside ask/create on an unresolved target, fall back to outer scope during linking.
				if (parent != IScope.NULLSCOPE) return parent;
			}
			if (current instanceof S_Species species) return scopeForSpeciesMembers(species, reference, parent);
			if (current instanceof StandaloneExperiment experiment) {
				final IScope base = parent == IScope.NULLSCOPE
						? scopeForBuiltInSpecies("experiment", reference, IScope.NULLSCOPE) : parent;
				return scopeForDeclaredMembers(experiment.getBlock(), reference, base);
			}
			if (current instanceof S_Global || current instanceof S_Experiment) {
				final Statement section = (Statement) current;
				IScope scope = parent == IScope.NULLSCOPE
						? scopeForBuiltInSpecies(current instanceof S_Global ? "model" : "experiment", reference,
								IScope.NULLSCOPE)
						: parent;
				if (current instanceof S_Global && current.eContainer() instanceof Block block) {
					scope = scopeForDeclaredMembers(block, reference, scope);
				}
				return scopeForDeclaredMembers(section.getBlock(), reference, scope);
			}
		}
		return null;
	}

	private IScope scopeForDeclaredMembers(final Block block, final EReference reference, final IScope parent) {
		if (block == null) return parent;
		final List<EObject> members = new ArrayList<>();
		for (final Statement statement : block.getStatements()) {
			if (isCompletionDeclaration(statement, reference)) { members.add(statement); }
		}
		return Scopes.scopeFor(members, parent);
	}

	private IScope scopeForBuiltInParent(final S_Species species, final EReference reference, final IScope parent) {
		boolean hasParent = false;
		for (final Facet facet : species.getFacets()) {
			if (!IKeyword.PARENT.equals(EGaml.getInstance().getKeyOf(facet)) || facet.getExpr() == null) continue;
			hasParent = true;
			final List<VariableRef> references = new ArrayList<>();
			if (facet.getExpr() instanceof VariableRef variableRef) { references.add(variableRef); }
			final Iterator<EObject> contents = EcoreUtil2.getAllContents(facet.getExpr(), true);
			while (contents.hasNext()) {
				if (contents.next() instanceof VariableRef variableRef) { references.add(variableRef); }
			}
			for (final VariableRef variableRef : references) {
				if (variableRef.getRef() instanceof S_Species) continue;
				final String name = variableRef.getRef() == null ? null : variableRef.getRef().getName();
				if (name != null) { return scopeForBuiltInSpecies(name, reference, parent); }
			}
		}
		return hasParent ? parent : scopeForBuiltInSpecies("agent", reference, parent);
	}

	private IScope scopeForSkills(final S_Species species, final EReference reference, final IScope parent) {
		IScope scope = parent;
		for (final Facet facet : species.getFacets()) {
			if (!IKeyword.SKILLS.equals(EGaml.getInstance().getKeyOf(facet)) || facet.getExpr() == null) continue;
			final List<EObject> skillReferences = new ArrayList<>();
			if (facet.getExpr() instanceof SkillRef || facet.getExpr() instanceof VariableRef) {
				skillReferences.add(facet.getExpr());
			}
			final Iterator<EObject> contents = EcoreUtil2.getAllContents(facet.getExpr(), true);
			while (contents.hasNext()) {
				final EObject object = contents.next();
				if (object instanceof SkillRef || object instanceof VariableRef) { skillReferences.add(object); }
			}
			for (final EObject skillReference : skillReferences) {
				final String name = EGaml.getInstance().getNameOfRef(skillReference);
				if (name != null && !name.isBlank()) { scope = scopeForBuiltInSkill(name, reference, scope); }
			}
		}
		return scope;
	}

	private IScope scopeForBuiltInSpecies(final String speciesName, final EReference reference, final IScope parent) {
		return builtinScopeProvider.getSpeciesMemberScope(speciesName,
				reference == GamlPackage.Literals.ACTION_REF__REF, parent);
	}

	private IScope scopeForBuiltInSkill(final String skillName, final EReference reference, final IScope parent) {
		return builtinScopeProvider.getSkillMemberScope(skillName,
				reference == GamlPackage.Literals.ACTION_REF__REF, parent);
	}

	private boolean isLocallyScoped(final EReference reference) {
		return reference == GamlPackage.Literals.VARIABLE_REF__REF
				|| reference == GamlPackage.Literals.ACTION_REF__REF;
	}

	private IScope scopeForBlock(final Block block, final EReference reference, final IScope parent) {
		final List<EObject> declarations = new ArrayList<>();
		for (final Statement statement : block.getStatements()) {
			if (reference == GamlPackage.Literals.ACTION_REF__REF) {
				if (statement instanceof S_Callable callable && callable.getName() != null) {
					declarations.add(callable);
				}
			} else if (statement instanceof VarDefinition definition && definition.getName() != null) {
				declarations.add(definition);
			}
		}
		return declarations.isEmpty() ? parent : Scopes.scopeFor(declarations, parent);
	}

	private S_Species enclosingSpecies(final EObject context) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			if (current instanceof S_Species species) return species;
		}
		return null;
	}

	private boolean isInheritanceFacet(final EObject context) {
		final Facet facet = enclosingFacet(context);
		final String key = facet == null ? null : EGaml.getInstance().getKeyOf(facet);
		return IKeyword.PARENT.equals(key) || IKeyword.SKILLS.equals(key);
	}

	private boolean isAspectFacet(final EObject context) {
		final Facet facet = enclosingFacet(context);
		return facet != null && IKeyword.ASPECT.equals(EGaml.getInstance().getKeyOf(facet));
	}

	private Facet enclosingFacet(final EObject context) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			if (current instanceof Facet facet) return facet;
		}
		return null;
	}

	private void collectInheritedSpecies(final S_Species species, final List<S_Species> result,
			final Set<S_Species> visited) {
		for (final Facet facet : species.getFacets()) {
			if (IKeyword.PARENT.equals(EGaml.getInstance().getKeyOf(facet))) {
				collectSpeciesReferences(facet, result, visited);
			}
		}
	}

	private void collectSpeciesReferences(final Facet facet, final List<S_Species> result,
			final Set<S_Species> visited) {
		if (facet.getExpr() == null) return;
		if (facet.getExpr() instanceof VariableRef reference) {
			collectSpeciesReference(reference, result, visited);
		}
		final Iterator<EObject> contents = EcoreUtil2.getAllContents(facet.getExpr(), true);
		while (contents.hasNext()) {
			if (contents.next() instanceof VariableRef reference) {
				collectSpeciesReference(reference, result, visited);
			}
		}
	}

	private void collectSpeciesReference(final VariableRef reference, final List<S_Species> result,
			final Set<S_Species> visited) {
		if (reference.getRef() instanceof S_Species species && visited.add(species)) {
			collectInheritedSpecies(species, result, visited);
			result.add(species);
		}
	}

	private IScope scopeForSpeciesAspects(final EObject context, final IScope parent) {
		final S_Species layer = enclosingSpecies(context);
		if (layer == null || layer.getName() == null || layer.eResource() == null) return parent;

		final List<S_Species> matchingSpecies = new ArrayList<>();
		final Iterator<EObject> contents = EcoreUtil2.getAllContents(layer.eResource(), true);
		while (contents.hasNext()) {
			final EObject object = contents.next();
			if (object instanceof S_Species species && species != layer
					&& layer.getName().equals(species.getName())) {
				matchingSpecies.add(species);
			}
		}

		IScope result = parent;
		final Set<S_Reflex> addedAspects = Collections.newSetFromMap(new IdentityHashMap<>());
		for (final S_Species species : matchingSpecies) {
			final List<S_Species> hierarchy = new ArrayList<>();
			final Set<S_Species> visited = Collections.newSetFromMap(new IdentityHashMap<>());
			collectInheritedSpecies(species, hierarchy, visited);
			hierarchy.add(species);
			for (final S_Species type : hierarchy) {
				if (type.getBlock() == null) continue;
				final List<EObject> aspects = new ArrayList<>();
				for (final Statement statement : type.getBlock().getStatements()) {
					if (statement instanceof S_Reflex reflex && IKeyword.ASPECT.equals(reflex.getKey())
							&& reflex.getName() != null && addedAspects.add(reflex)) {
						aspects.add(reflex);
					}
				}
				if (!aspects.isEmpty()) { result = Scopes.scopeFor(aspects, result); }
			}
		}
		return result;
	}

	@Override
	protected ISelectable getAllDescriptions(final Resource resource) {
		final GamlMultimapBasedSelectable result = new GamlMultimapBasedSelectable();
		final IQualifiedNameProvider provider = getNameProvider();
		final Iterator<EObject> iterator = EcoreUtil2.getAllContents(resource, true);
		while (iterator.hasNext()) {
			final EObject from = iterator.next();
			final QualifiedName qualifiedName = provider.apply(from);
			if (qualifiedName != null) {
				result.add(qualifiedName, new EObjectDescription(qualifiedName, from, null));
			}
		}
		return result;
	}

}