/*******************************************************************************************************
 *
 * GamlHyperlinkHelper.java, in gama.ui.editor, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.compiler.ui.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.URIConverter;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.jface.text.Region;
import org.eclipse.xtext.EcoreUtil2;
import org.eclipse.xtext.nodemodel.ILeafNode;
import org.eclipse.xtext.nodemodel.INode;
import org.eclipse.xtext.nodemodel.util.NodeModelUtils;
import org.eclipse.xtext.resource.XtextResource;
import org.eclipse.xtext.ui.editor.hyperlinking.HyperlinkHelper;
import org.eclipse.xtext.ui.editor.hyperlinking.IHyperlinkAcceptor;
import org.eclipse.xtext.ui.editor.hyperlinking.XtextHyperlink;
import org.eclipse.xtext.util.ITextRegion;

import gama.annotations.constants.IKeyword;
import gaml.compiler.EGaml;
import gaml.compiler.gaml.Expression;
import gaml.compiler.gaml.Facet;
import gaml.compiler.gaml.S_Reflex;
import gaml.compiler.gaml.S_Species;
import gaml.compiler.gaml.Statement;
import gaml.compiler.gaml.StringLiteral;
import gaml.compiler.gaml.VariableRef;
import gaml.compiler.indexer.GamlResourceIndexer;
import gaml.compiler.resource.GamlResource;

/**
 * Custom Xtext {@link HyperlinkHelper} for GAML.
 *
 * <p>
 * Resolves {@code aspect:} facet references to their {@code aspect} declarations across the current resource and its
 * transitive imports (since {@code aspect} blocks are parsed as {@code S_Other} statements rather than
 * {@code VarDefinition}s), and avoids creating dead hyperlinks to synthetic built-in/stub {@code *.xmi} resources.
 * </p>
 */
public class GamlHyperlinkHelper extends HyperlinkHelper {

	@Override
	public void createHyperlinksByOffset(final XtextResource resource, final int offset,
			final IHyperlinkAcceptor acceptor) {
		if (createAspectHyperlink(resource, offset, acceptor)) return;
		super.createHyperlinksByOffset(resource, offset, acceptor);
	}

	@Override
	public void createHyperlinksTo(final XtextResource from, final Region region, final EObject target,
			final IHyperlinkAcceptor acceptor) {
		if (from == null || target == null || from.getResourceSet() == null) return;
		final URI uri = EcoreUtil.getURI(target);
		final URIConverter uriConverter = from.getResourceSet().getURIConverter();
		final URI normalized = uri.isPlatformResource() ? uri : uriConverter.normalize(uri);
		// Skip synthetic *.xmi stub and built-in resources that have no backing editor storage.
		if (normalized == null || !normalized.isPlatformResource() && !normalized.isFile()) return;
		super.createHyperlinksTo(from, region, target, acceptor);
	}

	private boolean createAspectHyperlink(final XtextResource resource, final int offset,
			final IHyperlinkAcceptor acceptor) {
		if (!(resource instanceof GamlResource gamlResource) || resource.getParseResult() == null) return false;
		final ILeafNode leaf = NodeModelUtils.findLeafNodeAtOffset(resource.getParseResult().getRootNode(), offset);
		if (leaf == null || leaf.isHidden()) return false;
		final EObject semantic = NodeModelUtils.findActualSemanticObjectFor(leaf);
		final Facet aspectFacet = enclosingAspectFacet(semantic);
		if (aspectFacet == null || aspectFacet.getExpr() == null
				|| !isContainedIn(semantic, aspectFacet.getExpr())) return false;

		final Expression expr = aspectFacet.getExpr();
		final String aspectName = extractAspectName(expr);
		if (aspectName == null || aspectName.isBlank()) return false;

		final INode exprNode = NodeModelUtils.findActualNodeFor(expr);
		if (exprNode == null) return false;
		final ITextRegion textRegion = exprNode.getTextRegion();
		final Region region = new Region(textRegion.getOffset(), textRegion.getLength());

		final Statement aspectDecl = findAspectDeclaration(gamlResource, aspectFacet.eContainer(), aspectName);
		if (aspectDecl == null) return false;

		final EObject target = aspectDecl.getExpr() != null ? aspectDecl.getExpr() : aspectDecl;
		final URI uri = EcoreUtil.getURI(target);
		final URIConverter uriConverter = resource.getResourceSet().getURIConverter();
		final URI normalized = uri.isPlatformResource() ? uri : uriConverter.normalize(uri);
		if (normalized == null || !normalized.isPlatformResource() && !normalized.isFile()) return false;

		final XtextHyperlink link = getHyperlinkProvider().get();
		link.setHyperlinkRegion(region);
		link.setURI(normalized);
		link.setHyperlinkText("Aspect " + aspectName);
		acceptor.accept(link);
		return true;
	}

	private Statement findAspectDeclaration(final GamlResource resource, final EObject layerObj,
			final String aspectName) {
		final List<Resource> searchable = collectSearchableResources(resource);
		final Set<S_Species> initialSpecies = new LinkedHashSet<>();
		String speciesName = null;

		if (layerObj instanceof S_Species s) {
			speciesName = s.getName();
		} else if (layerObj instanceof Statement layer) {
			speciesName = collectLayerSpecies(layer, initialSpecies);
		}

		if (speciesName != null) {
			for (final Resource r : searchable) {
				final Iterator<EObject> it = EcoreUtil2.getAllContents(r, true);
				while (it.hasNext()) {
					final EObject obj = it.next();
					if (obj instanceof S_Species sp && sp != layerObj && speciesName.equals(sp.getName())) {
						initialSpecies.add(sp);
					}
				}
			}
		}

		if (!initialSpecies.isEmpty()) {
			final List<S_Species> ordered = new ArrayList<>();
			final Set<S_Species> visited = Collections.newSetFromMap(new IdentityHashMap<>());
			for (final S_Species sp : initialSpecies) {
				collectSpeciesAndParents(sp, ordered, visited);
			}
			for (final S_Species sp : ordered) {
				final Statement found = findAspectInSpecies(sp, aspectName);
				if (found != null) return found;
			}
		}

		// Fallback for dynamic display layers (e.g., agents value: <expr> aspect: myAspect)
		if (speciesName == null && initialSpecies.isEmpty()) {
			for (final Resource r : searchable) {
				final Iterator<EObject> it = EcoreUtil2.getAllContents(r, true);
				while (it.hasNext()) {
					final EObject obj = it.next();
					if (obj instanceof Statement st && IKeyword.ASPECT.equals(st.getKey())
							&& aspectName.equals(declarationAspectName(st))) {
						return st;
					}
				}
			}
		}
		return null;
	}

	private String collectLayerSpecies(final Statement layer, final Set<S_Species> out) {
		String name = speciesFromExpression(layer.getExpr(), out);
		if (name != null || !out.isEmpty()) return name;
		for (final Facet facet : layer.getFacets()) {
			final String key = EGaml.getInstance().getKeyOf(facet);
			if (IKeyword.SPECIES.equals(key) || IKeyword.VALUE.equals(key)) {
				name = speciesFromExpression(facet.getExpr(), out);
				if (name != null || !out.isEmpty()) return name;
			}
		}
		return null;
	}

	private String speciesFromExpression(final Expression expr, final Set<S_Species> out) {
		if (expr instanceof VariableRef ref) {
			final EObject target = ref.getRef();
			if (target instanceof S_Species sp && !sp.eIsProxy()) {
				out.add(sp);
				return sp.getName();
			}
			final INode node = NodeModelUtils.findActualNodeFor(ref);
			return node == null ? null : NodeModelUtils.getTokenText(node);
		}
		return null;
	}

	private List<Resource> collectSearchableResources(final GamlResource resource) {
		final List<Resource> result = new ArrayList<>();
		result.add(resource);
		final ResourceSet rs = resource.getResourceSet();
		if (rs == null) return result;
		for (final URI uri : GamlResourceIndexer.allImportsOf(resource).keySet()) {
			try {
				final Resource imported = rs.getResource(uri, true);
				if (imported != null) { result.add(imported); }
			} catch (final RuntimeException ignored) {
				// Ignore unreadable imports during hyperlink lookup.
			}
		}
		return result;
	}

	private void collectSpeciesAndParents(final S_Species species, final List<S_Species> ordered,
			final Set<S_Species> visited) {
		if (species == null || !visited.add(species)) return;
		ordered.add(species);
		for (final Facet facet : species.getFacets()) {
			if (!IKeyword.PARENT.equals(EGaml.getInstance().getKeyOf(facet)) || facet.getExpr() == null) continue;
			if (facet.getExpr() instanceof VariableRef ref && ref.getRef() instanceof S_Species parent) {
				collectSpeciesAndParents(parent, ordered, visited);
			}
			final Iterator<EObject> it = EcoreUtil2.getAllContents(facet.getExpr(), true);
			while (it.hasNext()) {
				if (it.next() instanceof VariableRef ref && ref.getRef() instanceof S_Species parent) {
					collectSpeciesAndParents(parent, ordered, visited);
				}
			}
		}
	}

	private Statement findAspectInSpecies(final S_Species species, final String aspectName) {
		if (species.getBlock() == null) return null;
		for (final Statement st : species.getBlock().getStatements()) {
			if (IKeyword.ASPECT.equals(st.getKey()) && aspectName.equals(declarationAspectName(st))) return st;
		}
		return null;
	}

	private String declarationAspectName(final Statement st) {
		if (st instanceof S_Reflex reflex && reflex.getName() != null) return reflex.getName();
		if (st.getExpr() != null) {
			final String fromExpr = extractAspectName(st.getExpr());
			if (fromExpr != null) return fromExpr;
		}
		for (final Facet facet : st.getFacets()) {
			if (IKeyword.NAME.equals(EGaml.getInstance().getKeyOf(facet)) && facet.getExpr() != null) {
				return extractAspectName(facet.getExpr());
			}
		}
		return null;
	}

	private String extractAspectName(final Expression expr) {
		if (expr instanceof StringLiteral literal) return literal.getOp();
		if (expr instanceof VariableRef ref) {
			final INode node = NodeModelUtils.findActualNodeFor(ref);
			return node == null ? null : NodeModelUtils.getTokenText(node);
		}
		return null;
	}

	private Facet enclosingAspectFacet(final EObject context) {
		for (EObject current = context; current != null; current = current.eContainer()) {
			if (current instanceof Facet facet) {
				return IKeyword.ASPECT.equals(EGaml.getInstance().getKeyOf(facet)) ? facet : null;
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

}
