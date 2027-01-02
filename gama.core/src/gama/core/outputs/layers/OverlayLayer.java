/*******************************************************************************************************
 *
 * OverlayLayer.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.outputs.layers;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import gama.annotations.constants.IKeyword;
import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.types.geometry.IShape;
import gama.api.ui.displays.IDisplaySurface;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.ILayerStatement;
import gama.api.ui.layers.LayerCoordinates;
import gama.api.ui.layers.IDisplayControlLayer;
import gama.gaml.statements.draw.UiControlStatement;

/**
 * Class OverlayLayer.
 *
 * @author drogoul
 * @since 23 févr. 2016
 *
 */
public class OverlayLayer extends GraphicLayer implements IDisplayControlLayer {

	private record Control(UiControlStatement statement, Rectangle2D localBounds, Object value, boolean enabled,
			double min, double max, double step, boolean continuous, String group) {}

	private record Interaction(Control control, Object preview) {}

	private volatile List<Control> controls = List.of();
	private final List<Control> drawingControls = new ArrayList<>();
	private final AtomicReference<Interaction> interaction = new AtomicReference<>();
	private final ScreenLayerDragController panelDrag = new ScreenLayerDragController(this);
	private volatile IDisplaySurface controlSurface;
	private volatile UiControlStatement hovered;

	public boolean isControlHovered(final UiControlStatement statement) { return hovered == statement; }

	public boolean isControlPressed(final UiControlStatement statement) {
		final Interaction current = interaction.get();
		return current != null && current.control().statement() == statement && hovered == statement;
	}

	private void refreshControls() {
		final IDisplaySurface surface = controlSurface;
		if (surface != null && !surface.isDisposed()) surface.updateDisplay(false);
	}

	public Object registerControl(final UiControlStatement statement, final Rectangle2D localBounds,
			final Object value, final boolean enabled, final double min, final double max, final double step,
			final boolean continuous, final String group) {
		final Rectangle2D copiedLocal = new Rectangle2D.Double(localBounds.getX(), localBounds.getY(),
				localBounds.getWidth(), localBounds.getHeight());
		final Control current = new Control(statement, copiedLocal, value, enabled, min, max, step, continuous, group);
		drawingControls.add(current);
		final Interaction active = interaction.get();
		if (active == null || active.control().statement() != statement) return value;
		if (sameControl(current, active.control())) return active.preview();
		interaction.compareAndSet(active, null);
		return value;
	}

	/**
	 * Instantiates a new overlay layer.
	 *
	 * @param layer
	 *            the layer
	 */
	public OverlayLayer(final ILayerStatement layer) {
		super(layer);
	}

	@Override
	public boolean isOverlay() {
		return getData().getCoordinates() != LayerCoordinates.WORLD;
	}

	@Override
	protected OverlayLayerData createData() {
		return new OverlayLayerData(definition);
	}

	@Override
	public OverlayLayerData getData() { return (OverlayLayerData) super.getData(); }

	@Override
	public Rectangle2D focusOn(final IShape geometry, final IDisplaySurface s) {
		return null;
	}

	@Override
	public String getType() { return IKeyword.OVERLAY; }

	@Override
	protected void privateDraw(final IGraphicsScope scope, final IGraphics g) throws GamaRuntimeException {
		if (!isOverlay()) {
			super.privateDraw(scope, g);
			return;
		}
		controlSurface = g.getSurface();
		panelDrag.attachSurface(controlSurface);
		drawingControls.clear();
		final Object previous = scope.getData(UiControlStatement.OVERLAY_SCOPE_KEY);
		scope.setData(UiControlStatement.OVERLAY_SCOPE_KEY, this);
		g.beginOverlay(this);
		boolean completed = false;
		try {
			final IAgent agent = scope.getAgent();
			scope.execute(((OverlayStatement) definition).getAspect(), agent, null);
			completed = true;
		} finally {
			scope.setData(UiControlStatement.OVERLAY_SCOPE_KEY, previous);
			controls = completed ? List.copyOf(drawingControls) : List.of();
			if (hovered != null && controls.stream().noneMatch(c -> c.statement() == hovered && c.enabled())) {
				hovered = null;
			}
			final Interaction active = interaction.get();
			if (active != null && controls.stream().noneMatch(c -> sameControl(c, active.control()))) {
				interaction.compareAndSet(active, null);
			}
			g.endOverlay();
		}
	}

	private Control controlAt(final int x, final int y) {
		if (!getData().isVisible()) return null;
		final double lx = x - getData().getPositionInPixels().getX();
		final double ly = y - getData().getPositionInPixels().getY();
		final List<Control> current = controls;
		for (int i = current.size() - 1; i >= 0; i--) {
			final Control c = current.get(i);
			if (c.enabled() && c.localBounds().contains(lx, ly)) return c;
		}
		return null;
	}

	@Override
	public boolean shouldDrawCornerAnchors() {
		return isOverlay() && panelDrag.isAnchorsVisible();
	}

	@Override
	public int getHighlightedCorner() {
		return isOverlay() ? panelDrag.getHighlightedCorner() : ScreenLayerDragController.CORNER_NONE;
	}

	private boolean prefersCornerResizeOverControl(final int x, final int y, final Control hitControl) {
		if (!isOverlay()) return false;
		if (hitControl == null) return panelDrag.hitCorner(x, y) != ScreenLayerDragController.CORNER_NONE;
		return panelDrag.hitCorner(x, y, ScreenLayerDragController.CORNER_OUTER_TIP_PX)
				!= ScreenLayerDragController.CORNER_NONE;
	}

	@Override
	public boolean containsControl(final int x, final int y) {
		return controlAt(x, y) != null || (isOverlay() && panelDrag.containsDraggableFrame(x, y));
	}

	@Override
	public boolean isControlCaptured() {
		return interaction.get() != null || panelDrag.isDragging();
	}

	@Override
	public boolean controlMouseDown(final int x, final int y, final int button) {
		if (button != 1) return false;
		final Control control = controlAt(x, y);
		if (prefersCornerResizeOverControl(x, y, control)) return panelDrag.mouseDown(x, y, button);
		if (control != null) {
			panelDrag.cancel();
			if (!interaction.compareAndSet(null, new Interaction(control, control.value()))) return true;
			controlMouseMove(x, y);
			if (!control.statement().isSlider()) refreshControls();
			return true;
		}
		return isOverlay() && panelDrag.mouseDown(x, y, button);
	}

	@Override
	public boolean controlMouseMove(final int x, final int y) {
		if (panelDrag.isDragging()) {
			if (hovered != null) {
				hovered = null;
			}
			return panelDrag.mouseMove(x, y);
		}
		final Control hit = controlAt(x, y);
		final Interaction current = interaction.get();
		if (current == null) {
			final boolean onCornerAnchor = prefersCornerResizeOverControl(x, y, hit);
			final UiControlStatement previousHover = hovered;
			hovered = (onCornerAnchor || hit == null) ? null : hit.statement();
			if (isOverlay()) {
				panelDrag.updateHover(x, y, hit != null && !onCornerAnchor);
			}
			if (previousHover != hovered) refreshControls();
			return false;
		}
		final UiControlStatement previousHover = hovered;
		hovered = hit == null ? null : hit.statement();
		final Control active = current.control();
		if (active.statement().isSlider()) {
			final double lx = x - getData().getPositionInPixels().getX();
			final double width = active.localBounds().getWidth();
			final double inset = UiControlStatement.getSliderTrackInset(width, active.localBounds().getHeight());
			final double fraction = Math.clamp((lx - active.localBounds().getX() - inset) / (width - 2 * inset), 0, 1);
			double next = active.min() + fraction * (active.max() - active.min());
			if (active.step() > 0 && fraction > 0 && fraction < 1) {
				next -= Math.IEEEremainder(next - active.min(), active.step());
			}
			final double preview = Math.clamp(next, active.min(), active.max());
			if (interaction.compareAndSet(current, new Interaction(active, preview))) {
				if (active.continuous() && !sameValue(preview, current.preview())) {
					activateControl(active, preview);
				}
				refreshControls();
			}
		} else if (previousHover != hovered) refreshControls();
		return true;
	}

	@Override
	public boolean controlMouseUp(final int x, final int y, final int button) {
		if (panelDrag.isDragging()) return panelDrag.mouseUp(x, y, button);
		if (interaction.get() == null || button != 1) return false;
		controlMouseMove(x, y);
		final Interaction current = interaction.getAndSet(null);
		if (current == null) return true;
		final Control active = current.control();
		final Object next = active.statement().isSlider() ? current.preview() : active.statement().changedValue(active.value());
		final double lx = x - getData().getPositionInPixels().getX();
		final double ly = y - getData().getPositionInPixels().getY();
		final boolean commit = getData().isVisible()
				&& controls.stream().anyMatch(c -> sameControl(c, active))
				&& (active.statement().isSlider() || active.localBounds().contains(lx, ly));
		if (commit && !active.continuous()
				&& (!active.statement().isSlider() || !sameValue(next, active.value()))) {
			activateControl(active, next);
		}
		refreshControls();
		return true;
	}

	private void activateControl(final Control active, final Object next) {
		final IDisplaySurface surface = controlSurface;
		final IGraphicsScope source = surface == null ? null : surface.getScope();
		if (source == null || source.isClosed()) return;
		final ITopLevelAgent owner = source.getRoot();
		if (owner == null || owner.dead()) return;
		owner.executeAction(ignored -> {
			final List<Control> current = controls;
			if (controlSurface != surface || surface.isDisposed() || surface.getScope() != source
					|| source.isClosed() || source.getRoot() != owner || owner.dead() || !getData().isVisible()
					|| current.stream().noneMatch(c -> sameControl(c, active))) return null;
			final List<Control> radioGroup = active.statement().isRadio()
					? current.stream().filter(c -> c.statement().isRadio() && Objects.equals(c.group(), active.group())).toList()
					: List.of();
			try (IGraphicsScope callback = source.copyForGraphics("for overlay control")) {
				GAMA.runAndUpdateAll(() -> callback.execute(s -> {
					if (active.statement().isRadio()) {
						final List<Control> changed = new ArrayList<>();
						for (final Control radio : radioGroup) {
							final boolean selected = radio.statement() == active.statement();
							if (!sameValue(radio.statement().getBoundValue(s), selected)) changed.add(radio);
							radio.statement().setBoundValue(s, selected);
						}
						for (final Control radio : changed) {
							radio.statement().notifyChange(s, radio.statement() == active.statement());
						}
					} else {
						active.statement().activate(s, next);
					}
					return null;
				}, owner, null));
			}
			return null;
		});
	}

	@Override
	public void cancelControlInteraction() {
		panelDrag.cancel();
		final Interaction previous = interaction.getAndSet(null);
		final UiControlStatement previousHover = hovered;
		hovered = null;
		if (previous != null || previousHover != null) refreshControls();
	}

	private static boolean sameValue(final Object first, final Object second) {
		return first instanceof Number a && second instanceof Number b
				? Double.compare(a.doubleValue(), b.doubleValue()) == 0 : Objects.equals(first, second);
	}

	private static boolean sameControl(final Control first, final Control second) {
		// Continuous commits change the binding without ending pointer capture.
		return first.statement() == second.statement() && first.enabled()
				&& first.localBounds().equals(second.localBounds())
				&& (first.continuous() || sameValue(first.value(), second.value())) && first.min() == second.min()
				&& first.max() == second.max() && first.step() == second.step() && first.continuous() == second.continuous()
				&& Objects.equals(first.group(), second.group());
	}

	@Override
	public void disableOn(final IDisplaySurface surface) {
		panelDrag.dispose();
		interaction.set(null);
		hovered = null;
		controls = List.of();
		controlSurface = null;
		super.disableOn(surface);
	}

	@Override
	public void dispose() {
		panelDrag.dispose();
		interaction.set(null);
		hovered = null;
		controls = List.of();
		drawingControls.clear();
		controlSurface = null;
		super.dispose();
	}

	@Override
	public boolean isProvidingCoordinates() {
		return false; // by default
	}

	@Override
	public boolean stayProportional() {
		return false;
	}

	@Override
	public boolean isProvidingWorldCoordinates() {
		return false; // by default
	}

}
