/*******************************************************************************************************
 *
 * IDisplayControlLayer.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.layers;

import java.util.List;

/** Pointer routing for controls drawn inside a display layer, in logical viewport pixels. */
public interface IDisplayControlLayer {

	boolean containsControl(int x, int y);

	boolean isControlCaptured();

	boolean controlMouseDown(int x, int y, int button);

	boolean controlMouseMove(int x, int y);

	boolean controlMouseUp(int x, int y, int button);

	void cancelControlInteraction();

	/**
	 * Combines zero, one, or multiple control layers (given in draw order, bottommost first) into a single
	 * {@link IDisplayControlLayer} that routes hit-testing and clicks topmost-first and clears stale hover states on
	 * sibling or obscured overlays.
	 */
	static IDisplayControlLayer compose(final List<IDisplayControlLayer> layers) {
		if (layers == null || layers.isEmpty()) return null;
		if (layers.size() == 1) return layers.get(0);
		final IDisplayControlLayer[] ordered = layers.toArray(IDisplayControlLayer[]::new);
		return new IDisplayControlLayer() {

			@Override
			public boolean containsControl(final int x, final int y) {
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (ordered[i].containsControl(x, y)) return true;
				}
				return false;
			}

			@Override
			public boolean isControlCaptured() {
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (ordered[i].isControlCaptured()) return true;
				}
				return false;
			}

			@Override
			public boolean controlMouseDown(final int x, final int y, final int button) {
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (ordered[i].controlMouseDown(x, y, button)) {
						for (int j = 0; j < ordered.length; j++) {
							if (j != i) { ordered[j].controlMouseMove(Integer.MIN_VALUE, Integer.MIN_VALUE); }
						}
						return true;
					}
				}
				return false;
			}

			@Override
			public boolean controlMouseMove(final int x, final int y) {
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (ordered[i].isControlCaptured()) return ordered[i].controlMouseMove(x, y);
				}
				boolean hitTop = false;
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (!hitTop && ordered[i].containsControl(x, y)) {
						hitTop = true;
						if (ordered[i].controlMouseMove(x, y)) return true;
					} else {
						ordered[i].controlMouseMove(Integer.MIN_VALUE, Integer.MIN_VALUE);
					}
				}
				return false;
			}

			@Override
			public boolean controlMouseUp(final int x, final int y, final int button) {
				for (int i = ordered.length - 1; i >= 0; i--) {
					if (ordered[i].controlMouseUp(x, y, button)) return true;
				}
				return false;
			}

			@Override
			public void cancelControlInteraction() {
				for (final IDisplayControlLayer layer : ordered) { layer.cancelControlInteraction(); }
			}
		};
	}
}
