/*******************************************************************************************************
 *
 * LayeredDisplayOutput.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import com.google.common.collect.Iterables;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.facet;
import gama.annotations.facets;
import gama.annotations.inside;
import gama.annotations.symbol;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.additions.registries.GamaAdditionRegistry;
import gama.api.annotations.serializer;
import gama.api.annotations.validator;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IDescriptionValidator;
import gama.api.compilation.serialization.ISymbolSerializer;
import gama.api.constants.IGamlIssue;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IExpressionDescription;
import gama.api.gaml.symbols.Facets;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.ui.IGamaView;
import gama.api.ui.IGui;
import gama.api.ui.IOutput;
import gama.api.ui.displays.DisplayDescription;
import gama.api.ui.displays.IDisplayCreator;
import gama.api.ui.displays.IDisplayData;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.ILayerStatement;
import gama.api.utils.GamlProperties;
import gama.api.utils.prefs.GamaPreferences;
import gama.core.outputs.LayeredDisplayOutput.DisplaySerializer;
import gama.core.outputs.LayeredDisplayOutput.DisplayValidator;
import gama.core.outputs.layers.AbstractLayerStatement;
import gama.core.outputs.layers.properties.CameraStatement;
import gama.core.outputs.layers.properties.LightStatement;
import gama.core.outputs.layers.properties.EffectsStatement;
import gama.core.outputs.layers.properties.RotationStatement;
import gama.dev.DEBUG;

/**
 * The Class LayerDisplayOutput.
 *
 * @author drogoul
 */
@symbol (
		name = { IKeyword.DISPLAY },
		kind = ISymbolKind.OUTPUT,
		with_sequence = true,
		concept = { IConcept.DISPLAY })
@facets (
		value = { @facet (
				name = IKeyword.VIRTUAL,
				type = IType.BOOL,
				optional = true,
				doc = @doc ("Declaring a display as virtual makes it invisible on screen, and only usable for display inheritance")),
				@facet (
						name = IKeyword.PARENT,
						type = IType.ID,
						optional = true,
						doc = @doc ("Declares that this display inherits its layers and attributes from the parent display named as the argument. Expects the identifier of the parent display or a string if the name of the parent contains spaces")),
				@facet (
						name = IKeyword.BACKGROUND,
						type = IType.COLOR,
						optional = true,
						doc = @doc ("Allows to fill the background of the display and its toolbar with a specific color. Beware that this color, used in the UI, will not be affected by the light used in the display.")),
				@facet (
						name = IKeyword.NAME,
						type = IType.ID,
						optional = false,
						doc = @doc ("the identifier of the display, so that it can be referenced by other elements")),
				@facet (
						name = IKeyword.TITLE,
						type = IType.STRING,
						optional = true,
						doc = @doc ("the title of the display, which will be shown in the UI. If not specified, the identifier of the display will be used")),
				// WARNING VALIDER EN VERIFIANT LE TYPE DU DISPLAY
				@facet (
						name = IKeyword.RENDERER,
						type = IType.ID,
						optional = true,
						doc = @doc ("Selects the rendering subsystem, e.g. Java2D for planar models or OpenGL for 3D models. Defaults to the renderer configured in preferences. Legacy `type:` is accepted with a deprecation warning.")),
				@facet (
						name = "antialias",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Indicates whether to use advanced antialiasing for the display or not. The default value is the one indicated in the preferences of GAMA ('false' is its factory default). Antialising produces smoother outputs, but comes with a cost in terms of speed and memory used. ")),

				@facet (
						name = IKeyword.REFRESH,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Indicates the condition under which this output should be refreshed (default is true)")),
				@facet (
						name = IKeyword.TOOLBAR,
						type = { IType.BOOL, IType.COLOR },
						optional = true,
						doc = @doc ("Indicates whether the top toolbar of the display view should be initially visible or not. If a color is passed, then the background of the toolbar takes this color")),
				@facet (
						name = IKeyword.FULLSCREEN,
						type = { IType.BOOL, IType.INT },
						optional = true,
						doc = @doc ("Indicates, when using a boolean value, whether or not the display should cover the whole screen (default is false). When true, uses the monitor containing the display's window. If an integer is passed, specifies also the screen to use: 0 for the primary monitor, 1 for the secondary one, and so on and so forth. If the monitor is not available, the last available one is used")),
				@facet (
						name = "show_fps",
						internal = true,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Allows to enable/disable the drawing of the number of frames per second")),
				@facet (
						name = "axes",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Allows to enable/disable the drawing of the world shape and the ordinate axes. Default can be configured in __PREFS__")),
				@facet (
						name = IKeyword.ORTHOGRAPHIC_PROJECTION,
						internal = true,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Allows to enable/disable the orthographic projection. Default can be configured in __PREFS__")),

				@facet (
						name = "map_order",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("In OpenGL displays, draw world layers and drawings in traversal order instead of using 3D depth. Intended for flat maps: later drawings cover earlier drawings regardless of elevation. Overrides the OpenGL map-order preference; defaults to that preference, initially false.")),

				/// LIGHT FACETS
				@facet (
						name = IKeyword.IS_LIGHT_ON,
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Allows to enable/disable the light at once. Default is true")),
				@facet (
						name = "locked",
						type = IType.BOOL,
						optional = true,
						doc = @doc ("Allows to lock/unlock a 2D display when it opens. For 3D displays please use the `camera` statement")),
				@facet (
						name = "draw_diffuse_light",
						type = IType.BOOL,
						optional = true,
						doc = @doc (
								deprecated = "Define it in the various 'light' statements instead with 'show: true/false'",
								value = "Allows to show/hide a representation of the lights. Default is false.")),

				/// CAMERA FACETS
				@facet (
						name = IKeyword.CAMERA,
						type = IType.STRING,
						optional = true,
						doc = @doc ("""
								Allows to define the name of the camera to use. Default value is 'default'. \
								Accepted values are (1) the name of one of the cameras defined using the 'camera' statement or \
								(2) one of the preset cameras, accessible using constants: #from_above, #from_left, #from_right, \
								#from_up_left, #from_up_right, #from_front, #from_up_front, #isometric""")),
				/// END CAMERA FACETS

				@facet (
						name = IKeyword.KEYSTONE,
						type = IType.CONTAINER,
						optional = true,
						doc = @doc ("Set the position of the 4 corners of your screen ([topLeft,topRight,botLeft,botRight]), in (x,y) coordinate ( the (0,0) position is the top left corner, while the (1,1) position is the bottom right corner). The default value is : [{0,0},{1,0},{0,1},{1,1}]")),
				@facet (
						name = "z_near",
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("Set the distances to the near depth clipping planes. Must be positive. To preserve depth-buffer precision, values smaller than z_far / 100000 are raised to that limit.")),
				@facet (
						name = "z_far",
						type = IType.FLOAT,
						optional = true,
						doc = @doc ("Set the distances to the far depth clipping planes. Must be positive.")),
				@facet (
						name = IKeyword.AUTOSAVE,
						type = { IType.BOOL, IType.POINT, IType.STRING },
						optional = true,
						doc = @doc ("""
								Allows to save this display on disk. This facet accepts bool, point or string values. \
								If it is false or nil, nothing happens. 'true' will save it at a resolution of 500x500 with a standard name \
								(containing the name of the model, display, resolution, cycle and time). A non-nil point will change that resolution. A non-nil string will keep 500x500 and change the filename \
								(if it is not dynamically built, the previous file will be erased). Note that setting autosave to true in a display will synchronize all the displays defined in the experiment""")), },
		omissible = IKeyword.NAME)
@inside (
		symbols = { IKeyword.OUTPUT, IKeyword.PERMANENT })
@validator (DisplayValidator.class)
@serializer (DisplaySerializer.class)
@doc (
		value = "A display refers to an independent and mobile part of the interface that can display species, images, texts or charts. "
				+ "Declare persistent presentation variables in the enclosing output or permanent block, not directly inside the display. "
				+ "These locals are available in display facets, layers and inline handlers, including remote callbacks. "
				+ "Ordinary temporary declarations inside graphics blocks and event handlers retain their execution lifetime.",
		usages = { @usage (
				value = "The general syntax is:",
				examples = @example (
						value = "display my_display [additional options] { ... }",
						isExecutable = false)),
				@usage (
						value = "Each display can include different layers (like in a GIS).",
						examples = { @example (
								value = "display gridWithElevationTriangulated renderer: opengl {",
								isExecutable = false),
								@example (
										value = "	grid cell elevation: true triangulation: true;",
										isExecutable = false),
								@example (
										value = "	species people aspect: base;",
										isExecutable = false),
								@example (
										value = "}",
										isExecutable = false) }) })
public class LayeredDisplayOutput extends AbstractOutput implements IOutput.Display {

	static {
		DEBUG.OFF();
	}

	/** The layers. */
	private final List<ILayerStatement> layers;

	/** The cameras. */
	private final List<CameraStatement> cameras;

	/** The lights. */
	private final List<LightStatement> lights;

	/** The rotation. */
	private RotationStatement rotation;

	/** The visual effects options. */
	private EffectsStatement effects;

	/** The surface. */
	protected IDisplaySurface surface;

	/** The index. */
	private int index;

	/** The data. */
	private final IDisplayData data = new LayeredDisplayData();

	/**
	 * The Class DisplaySerializer.
	 */
	public static class DisplaySerializer implements ISymbolSerializer {

		/**
		 * Method collectPluginsInFacetValue()
		 *
		 * @see gama.api.compilation.serialization.SymbolSerializer#collectPluginsInFacetValue(gama.gaml.descriptions.SymbolDescription,
		 *      java.lang.String, java.util.Set)
		 */
		@Override
		public void collectMetaInformationInFacetValue(final IDescription desc, final String key,
				final GamlProperties plugins) {
			ISymbolSerializer.super.collectMetaInformationInFacetValue(desc, key, plugins);
			if (RENDERER.equals(key)) {
				final IExpressionDescription exp = desc.getFacet(RENDERER);
				if (exp.getExpression() != null) {
					final String type = exp.getExpression().literalValue();
					final IDisplayCreator dd = gama.api.GAMA.getGui().getDisplayDescriptionFor(type);
					if (dd != null) { plugins.put(GamlProperties.PLUGINS, dd.getDefiningPlugin()); }
				}
			}
		}

	}

	/**
	 * The Class InfoValidator.
	 */
	public static class DisplayValidator implements IDescriptionValidator<IDescription> {

		/**
		 * Method validate()
		 *
		 * @see gama.api.compilation.descriptions.IDescriptionValidator#validate(gama.api.compilation.descriptions.IDescription)
		 */
		@Override
		public void validate(final IDescription d) {

			if (!handleInheritance(d, new HashSet<>())) return;

			IExpressionDescription name = d.getFacet(NAME);
			IExpressionDescription title = d.getFacet(TITLE);
			if (name != null && title == null) { d.setFacetExprDescription(TITLE, name.compileAsLabel()); }

			final IExpressionDescription auto = d.getFacet(AUTOSAVE);
			if (auto != null && auto.getExpression().isConst() && TRUE.equals(auto.getExpression().literalValue())) {
				d.info("With autosave enabled, GAMA must remain the frontmost window and the display must not be covered or obscured by other windows",
						IGamlIssue.GENERAL, auto.getTarget(), AUTOSAVE);
			}
			// Are we in OpenGL world ?
			IExpressionDescription type = d.getFacet(RENDERER);
			final boolean isOpenGLDefault = !GamaPreferences.Displays.CORE_DISPLAY.getValue();
			if (type == null) {
				type = GAML.getExpressionDescriptionFactory()
						.createConstant(isOpenGLDefault ? IKeyword._3D : IKeyword._2D);
				d.setFacetExprDescription(RENDERER, type);
			}
			String cand = "";
			// Addresses and fixes Issue 833.
			final String s = type.getExpression().literalValue();
			if (!GamaAdditionRegistry.getDisplays().containsKey(s) && !gama.api.GAMA.isInHeadLessMode()) {
				// In headless mode, all displays should be accepted
				cand = GamaAdditionRegistry.getDisplays().keySet().stream().findFirst().get();

				d.warning(
						s + " is not a valid display type. Valid types are:"
								+ GamaAdditionRegistry.getDisplays().keySet()
								+ ". Gama will fallback to first valid type (" + cand + ")",
						IGamlIssue.UNKNOWN_KEYWORD, RENDERER);

				d.setFacet(RENDERER, GAML.getExpressionFactory().createConst(cand, Types.STRING));
			}

		}

		/**
		 * @param d
		 */
		private boolean handleInheritance(final IDescription d, final Set<IDescription> ancestors) {
			final IExpressionDescription parentExp = d.getFacet(PARENT);
			if (parentExp == null) return true;
			if (!ancestors.add(d)) {
				d.error("Circular display inheritance.", IGamlIssue.WRONG_CONTEXT, PARENT);
				return false;
			}
			if (!parentExp.getExpression().isConst()) {
				d.error("The parent display name must be a constant");
				return false;
			}
			final String string = parentExp.getExpression().literalValue();
			return handleInheritance(d, string, ancestors);
		}

		/**
		 * Handle inheritance.
		 *
		 * @param d
		 *            the d
		 * @param string
		 *            the string
		 */
		private boolean handleInheritance(final IDescription d, final String string, final Set<IDescription> ancestors) {
			final IDescription output = d.getEnclosingDescription();
			for (final IDescription parentDisplay : output.getChildrenWithKeyword(DISPLAY)) {
				if (parentDisplay.getName().equals(string)) {
					if (!handleInheritance(parentDisplay, ancestors)) return false;
					handleInheritanceBetween(d, parentDisplay);
					return true;
				}
			}
			d.error("No parent display named '" + string + "' found");
			return false;
		}

		/**
		 * Handle inheritance.
		 *
		 * @param child
		 *            the child
		 * @param parent
		 *            the parent
		 */
		private void handleInheritanceBetween(final IDescription child, final IDescription parent) {
			final Facets childFacets = child.getFacets();
			final boolean hasVirtual = childFacets.containsKey(VIRTUAL);
			final Facets parentFacets = parent.getFacets();
			childFacets.complementWith(parentFacets);
			if (!hasVirtual) { childFacets.remove(VIRTUAL); }
			child.replaceChildrenWith(Iterables.concat(parent.getOwnChildren(), child.getOwnChildren()));

		}

	}

	/**
	 * Instantiates a new layered display output.
	 *
	 * @param desc
	 *            the desc
	 */
	public LayeredDisplayOutput(final IDescription desc) {
		super(desc);
		if (hasFacet(IKeyword.RENDERER)) { getData().setDisplayType(getLiteral(IKeyword.RENDERER)); }
		layers = new CopyOnWriteArrayList<>();
		cameras = new ArrayList<>();
		lights = new ArrayList<>();
	}

	@Override
	public boolean init(final IScope scope) throws GamaRuntimeException {
		final boolean result = super.init(scope);
		if (!result) return false;
		final IScope displayScope = getScope();
		if (rotation != null) {
			getData().setRotation(rotation.getDefinition());
			rotation.init(displayScope);
		}
		for (CameraStatement s : cameras) {
			getData().addCameraDefinition(s.getDefinition());
			s.init(displayScope);
		}
		for (LightStatement s : lights) {
			getData().addLightDefinition(s.getDefinition());
			s.init(displayScope);
		}
		getData().initWith(getScope(), description);
		if (effects != null) {
			effects.apply(displayScope, getData(), true);
		}

		for (final ILayerStatement layer : getLayers()) {
			layer.setDisplayOutput(this);
			if (!getScope().init(layer).passed()) return false;
		}
		//
		// final IExpression sync = getFacet("synchronized");
		// if (sync != null) { setSynchronized(Cast.asBool(getScope(),
		// sync.value(getScope()))); }

		createSurface(getScope());
		return true;
	}

	@Override
	public boolean step(final IScope scope) throws GamaRuntimeException {
		for (final ILayerStatement layer : getLayers()) {
			try {
				getScope().setCurrentSymbol(layer);
				getScope().step(layer);
			} finally {
				scope.setCurrentSymbol(null);
			}
		}
		return true;
	}

	@Override
	public void refreshDynamicData() {
		refreshDynamicDataIfNeeded();
	}

	@Override
	public boolean syncEffectToggle(final String effectKey, final boolean enabled) {
		if (effectKey == null) return false;
		final IGraphicsScope source = getScope();
		if (source == null || source.isClosed()) return false;
		final var owner = source.getRoot();
		if (owner == null || owner.dead()) return false;

		gama.api.gaml.expressions.IExpression<?> expr = null;
		Number numericDefault = null;
		if (IKeyword.DOF.equals(effectKey)) {
			final String camName = getData().getCameraName();
			for (final CameraStatement cs : cameras) {
				if (cs != null && java.util.Objects.equals(camName, cs.getDefinition().getName())) {
					expr = cs.getDefinition().getFacetExpr(IKeyword.DOF);
					break;
				}
			}
			numericDefault = 0.5d;
		} else if (IKeyword.GROUND.equals(effectKey)) {
			for (final LightStatement ls : lights) {
				if (ls != null && gama.api.ui.layers.ILightDefinition.ambient.equals(ls.getDefinition().getName())) {
					expr = ls.getDefinition().getFacetExpr(IKeyword.GROUND);
					break;
				}
			}
		} else if (effects != null) {
			expr = effects.getEffectFacetExpr(effectKey);
			numericDefault = switch (effectKey) {
				case IKeyword.AO -> 0.65d;
				case IKeyword.BLOOM -> 0.5d;
				case IKeyword.FOG -> 0.5d;
				case IKeyword.TOON -> 4;
				case IKeyword.RIM -> 0.45d;
				case IKeyword.VIGNETTE -> 0.35d;
				default -> null;
			};
		}

		final var writer = EffectsStatement.buildToggleWriter(expr, enabled, numericDefault);
		if (writer == null) return false;
		owner.executeAction(ignored -> {
			if (source.isClosed() || owner.dead()) return null;
			try (IGraphicsScope callback = source.copyForGraphics("for effect toggle")) {
				gama.api.GAMA.runAndUpdateAll(() -> callback.execute(s -> {
					writer.accept(s);
					return null;
				}, owner, null));
			}
			return null;
		});
		return true;
	}

	private void refreshDynamicDataIfNeeded() {
		final var facets = description == null ? null : description.getFacets();
		final boolean effectsDynamic = effects != null && effects.hasDynamicOptions();
		if (!getData().hasDynamicData(facets) && !effectsDynamic) return;
		final IGraphicsScope source = getScope();
		// Input callbacks and simulation updates can refresh the same display concurrently.
		try (IGraphicsScope refreshScope = source.copyForGraphics("for display update")) {
			refreshScope.setGraphics(source.getGraphics());
			getData().update(refreshScope, facets);
			if (effectsDynamic) {
				effects.apply(refreshScope, getData(), false);
			}
		}
	}

	@Override
	public void update() throws GamaRuntimeException {
		if (surface == null) return;
		refreshDynamicDataIfNeeded();
		super.update();
	}

	/** Phase 1 of overlapped multi-display synchronized update. Returns true if {@link #awaitUpdate()} must be called. */
	public boolean triggerUpdate() throws GamaRuntimeException {
		if (surface == null) return false;
		refreshDynamicDataIfNeeded();
		return view != null && view.triggerUpdate(this);
	}

	/** Phase 2 of overlapped multi-display synchronized update. */
	public void awaitUpdate() {
		if (view != null) { view.awaitUpdate(); }
	}

	@Override
	public void dispose() {
		if (disposed) return;
		// setSynchronized(false);
		super.dispose();
		if (surface != null) { surface.dispose(); }
		surface = null;
		getLayers().clear();
		getData().dispose();
	}

	/**
	 * Creates the surface.
	 *
	 * @param scope
	 *            the scope
	 */
	protected void createSurface(final IScope scope) {
		if (surface != null) {
			surface.outputReloaded();
			return;
		}
		if (scope.getExperiment().isHeadless()) {
			// If in headless mode, we need to get the 'image' surface
			getData().setDisplayType(IKeyword.IMAGE);
		} else if (getData().is3D()) return;
		surface = scope.getGui().createDisplaySurfaceFor(this, null);
	}

	@Override
	public String getViewId() {
		if (getData().isWeb()) return IGui.GL_LAYER_VIEW_ID3;
		IDisplayCreator creator = GamaAdditionRegistry.getDisplay(getData().getDisplayType());
		if (creator instanceof DisplayDescription dd && !dd.getViewId().isEmpty()) return dd.getViewId();
		if (getData().isOpenGL2()) return IGui.GL_LAYER_VIEW_ID2;
		if (getData().is3D()) return IGui.GL_LAYER_VIEW_ID2;
		return IGui.LAYER_VIEW_ID;
	}

	/**
	 * Returns {@code 2} ({@code IWorkbenchPage.VIEW_CREATE}) so that display views are created silently, without being
	 * immediately activated or rendered.
	 *
	 * <p>
	 * When an experiment has several displays they are all opened in sequence before
	 * {@link gama.ui.experiment.commands.ArrangeDisplayViews} rearranges them into the requested sash layout. Using
	 * {@code VIEW_ACTIVATE} (the default {@code 1}) causes E4 to show, activate and fully render each view as soon as
	 * it is created, producing N intermediate layout passes (and the "split view appearing and immediately
	 * disappearing" artefact the user perceives as a 1–2 s lag).
	 * </p>
	 * <p>
	 * With {@code VIEW_CREATE} the part is constructed but kept invisible. The layout pass in
	 * {@link gama.ui.experiment.commands.ArrangeDisplayViews#showDisplays} then calls
	 * {@code EPartService.showPart(part, PartState.VISIBLE)} for all displays at once, after the sash hierarchy is
	 * already in place, so only one final render happens.
	 * </p>
	 *
	 * @return {@code 2} ({@code IWorkbenchPage.VIEW_CREATE})
	 */
	@Override
	protected int viewOpenMode() {
		// Once the startup layout pass has already run, dynamically opened displays must activate immediately instead
		// of staying hidden in VIEW_CREATE state.
		final IScope scope = getScope();
		if (scope != null && scope.getExperiment() != null
				&& scope.getExperiment().getOutputManager() instanceof ExperimentOutputManager eom
				&& eom.isLayoutApplied())
			return 1;
		return 2;
	}

	/**
	 * Gets the surface.
	 *
	 * @return the surface
	 */
	public IDisplaySurface getSurface() { return surface; }

	@Override
	public List<? extends ISymbol> getChildren() {
		return getLayers();
	}

	@Override
	public void setChildren(final Iterable<? extends ISymbol> commands) {
		final List<AbstractLayerStatement> list = new ArrayList<>();
		for (final ISymbol s : commands) {
			switch (s) {
				case CameraStatement cs -> cameras.add(cs);
				case RotationStatement rs -> rotation = rs;
				case EffectsStatement es -> effects = es;
				case LightStatement ls -> lights.add(ls);
				case null, default -> {
					list.add((AbstractLayerStatement) s);
				}
			}

		}
		setLayers(list);

	}

	/**
	 * Sets the surface.
	 *
	 * @param surface
	 *            the new surface
	 */
	@Override
	public void setSurface(final IDisplaySurface surface) {
		this.surface = surface;
		if (surface == null) { view = null; }
	}

	/**
	 * Gets the image.
	 *
	 * @return the image
	 */
	public BufferedImage getImage() {
		return surface == null ? null : surface.getImage(surface.getWidth(), surface.getHeight());
	}

	/**
	 * Gets the image.
	 *
	 * @param w
	 *            the w
	 * @param h
	 *            the h
	 * @return the image
	 */
	public BufferedImage getImage(final int w, final int h) {
		return surface == null ? null : surface.getImage(w, h);
	}

	/**
	 * Sets the layers.
	 *
	 * @param layers
	 *            the new layers
	 */
	public void setLayers(final List<AbstractLayerStatement> layers) {
		this.layers.clear();
		this.layers.addAll(layers);
	}

	/**
	 * Gets the layers.
	 *
	 * @return the layers
	 */
	@Override
	public List<ILayerStatement> getLayers() { return layers; }

	@Override
	public void setPaused(final boolean paused) {
		final boolean wasPaused = isPaused();
		super.setPaused(paused);
		if (surface == null) return;
		if (getData().is3D()) { ((IDisplaySurface.OpenGL) surface).setPaused(paused); }
		if (wasPaused && !paused) { surface.updateDisplay(false, null); }
	}

	/**
	 * Gets the data.
	 *
	 * @return the data
	 */
	@Override
	public IDisplayData getData() { return data; }

	/**
	 * Gets the index.
	 *
	 * @return the index
	 */
	public int getIndex() { return index; }

	/**
	 * Sets the index.
	 *
	 * @param index
	 *            the new index
	 */
	public void setIndex(final int index) { this.index = index; }

	@Override
	public boolean isAutoSave() {
		final IExpression<?> e = getFacet(IKeyword.AUTOSAVE);
		if (e == null || e == GAML.getExpressionFactory().getFalse()) return false;
		return true;
	}

	/**
	 * Zoom.
	 *
	 * @param mode
	 *            the mode
	 */
	public void zoom(final int mode) {
		if (mode < 0) {
			surface.zoomOut();
		} else if (mode == 0) {
			surface.zoomFit();
		} else {
			surface.zoomIn();
		}
	}

	@Override
	public IGamaView.Display getView() { return (IGamaView.Display) super.getView(); }

	@Override
	public boolean containsChart() {
		for (final ILayerStatement layer : getLayers()) {
			if (layer instanceof ILayerStatement.Chart) return true;
		}
		return false;
	}

	/**
	 * Release view.
	 */
	public void releaseView() {
		view = null;
	}

	@Override
	protected IGraphicsScope buildScopeFrom(final IScope scope) {
		return scope.copyForGraphics("of " + getDescription().getKeyword() + " " + getName());
	}

	@Override
	public IGraphicsScope getScope() { return (IGraphicsScope) super.getScope(); }

	@Override
	protected boolean shouldOpenView() {
		return !IKeyword.IMAGE.equals(getData().getDisplayType());
	}

	/**
	 * Link scope with graphics.
	 */
	public void linkScopeWithGraphics() {
		IGraphicsScope scope = getScope();
		IDisplaySurface surface = getSurface();
		if (scope == null || surface == null) return;
		scope.setGraphics(surface.getIGraphics());
	}

	// @Override
	// public String getTitle() { return getLiteral(IKeyword.TITLE); }

	// @Override
	// public void setTitle(final String newTitle) {
	// this.setFacet(IKeyword.TITLE, GAML.getExpressionDescriptionFactory().createConstant(newTitle));
	// }
}
