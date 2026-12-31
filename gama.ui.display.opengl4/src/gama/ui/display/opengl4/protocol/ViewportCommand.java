/*******************************************************************************************************
 *
 * ViewportCommand.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

import java.util.concurrent.CompletableFuture;

/**
 * Pure-data interactive viewport commands sent from the UI/surface to the GPU engine.
 */
public sealed interface ViewportCommand permits ViewportCommand.RequestPick, ViewportCommand.RequestSnapshot,
		ViewportCommand.UpdateCamera, ViewportCommand.UpdateKeystone {

	/**
	 * Requests color-buffer picking at physical framebuffer coordinates {@code (physX, physY)}.
	 *
	 * @param physX
	 *            physical X pixel coordinate (left-to-right)
	 * @param physY
	 *            physical Y pixel coordinate (top-to-bottom)
	 * @param out
	 *            future completed with the pick result
	 */
	record RequestPick(int physX, int physY, CompletableFuture<PickResult> out) implements ViewportCommand {
	}

	/**
	 * Requests an offscreen or framebuffer snapshot readback in BGRA format.
	 *
	 * @param width
	 *            requested snapshot width in pixels
	 * @param height
	 *            requested snapshot height in pixels
	 * @param bgraOut
	 *            future completed with packed BGRA pixel data
	 */
	record RequestSnapshot(int width, int height, CompletableFuture<int[]> bgraOut) implements ViewportCommand {
	}

	/**
	 * Updates the active camera configuration immediately without waiting for a simulation step.
	 *
	 * @param camera
	 *            new camera state
	 */
	record UpdateCamera(CameraState camera) implements ViewportCommand {
	}

	/**
	 * Updates interactive keystone corners and helper overlay state.
	 *
	 * @param corners8
	 *            eight normalized keystone corner coordinates {@code [x0,y0, x1,y1, x2,y2, x3,y3]}
	 * @param showHelper
	 *            whether the keystone corner handles should be drawn
	 * @param selectedCorner
	 *            index of the currently selected corner ({@code -1} if none)
	 * @param hoveredCorner
	 *            index of the currently hovered corner ({@code -1} if none)
	 */
	record UpdateKeystone(float[] corners8, boolean showHelper, int selectedCorner, int hoveredCorner)
			implements ViewportCommand {
	}
}
