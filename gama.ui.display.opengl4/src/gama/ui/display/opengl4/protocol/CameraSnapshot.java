/*******************************************************************************************************
 *
 * CameraSnapshot.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Immutable camera and viewport snapshot published via {@code volatile} from the GPU engine for lock-free O(1) reads
 * on the surface and simulation threads.
 *
 * <p>
 * All 4x4 matrices ({@code viewMatrix16}, {@code projMatrix16}, {@code viewProj16}, {@code invViewProj16}) are stored in
 * column-major OpenGL order.
 * </p>
 *
 * @param eyeX
 *            camera eye X
 * @param eyeY
 *            camera eye Y
 * @param eyeZ
 *            camera eye Z
 * @param targetX
 *            look-at target X
 * @param targetY
 *            look-at target Y
 * @param targetZ
 *            look-at target Z
 * @param upX
 *            camera up vector X
 * @param upY
 *            camera up vector Y
 * @param upZ
 *            camera up vector Z
 * @param rightX
 *            camera right vector X
 * @param rightY
 *            camera right vector Y
 * @param rightZ
 *            camera right vector Z
 * @param orientX
 *            camera orientation/forward vector X
 * @param orientY
 *            camera orientation/forward vector Y
 * @param orientZ
 *            camera orientation/forward vector Z
 * @param logicalWidth
 *            logical viewport width in UI units
 * @param logicalHeight
 *            logical viewport height in UI units
 * @param physicalWidth
 *            physical framebuffer width in pixels
 * @param physicalHeight
 *            physical framebuffer height in pixels
 * @param xRatio
 *            horizontal pixels-per-world-unit ratio
 * @param yRatio
 *            vertical pixels-per-world-unit ratio
 * @param viewMatrix16
 *            16-float column-major view matrix
 * @param projMatrix16
 *            16-float column-major projection matrix
 * @param viewProj16
 *            16-float column-major {@code proj * view} matrix
 * @param invViewProj16
 *            16-float column-major inverse of {@code viewProj16}
 * @param visMinX
 *            visible world bounds minimum X
 * @param visMinY
 *            visible world bounds minimum Y
 * @param visMaxX
 *            visible world bounds maximum X
 * @param visMaxY
 *            visible world bounds maximum Y
 */
public record CameraSnapshot(float eyeX, float eyeY, float eyeZ, float targetX, float targetY, float targetZ, float upX,
		float upY, float upZ, float rightX, float rightY, float rightZ, float orientX, float orientY, float orientZ,
		int logicalWidth, int logicalHeight, int physicalWidth, int physicalHeight, float xRatio, float yRatio,
		float[] viewMatrix16, float[] projMatrix16, float[] viewProj16, float[] invViewProj16, float visMinX,
		float visMinY, float visMaxX, float visMaxY) {

	/**
	 * Unprojects top-down physical framebuffer pixel coordinates {@code (physX, physY)} and an NDC depth {@code ndcZ} in
	 * {@code [-1, 1]} into world coordinates {@code out3}.
	 *
	 * @param physX
	 *            physical X coordinate in {@code [0, physicalWidth]} (left-to-right)
	 * @param physY
	 *            physical Y coordinate in {@code [0, physicalHeight]} (top-to-bottom)
	 * @param ndcZ
	 *            normalized device Z coordinate in {@code [-1, 1]} ({@code -1} near plane, {@code +1} far plane)
	 * @param out3
	 *            output array receiving {@code [worldX, worldY, worldZ]} (length >= 3)
	 * @return {@code true} if the snapshot had valid dimensions/matrix and produced finite coordinates
	 */
	public boolean unproject(final float physX, final float physY, final float ndcZ, final float[] out3) {
		if (out3 == null || out3.length < 3 || invViewProj16 == null || invViewProj16.length < 16
				|| physicalWidth <= 0 || physicalHeight <= 0) {
			return false;
		}
		final float ndcX = 2.0f * physX / physicalWidth - 1.0f;
		// Flip Y because physical window/mouse coordinates are top-down while OpenGL NDC Y is bottom-up.
		final float ndcY = 1.0f - 2.0f * physY / physicalHeight;
		final Vector3f world = new Matrix4f().set(invViewProj16).transformProject(ndcX, ndcY, ndcZ, new Vector3f());
		if (!Float.isFinite(world.x) || !Float.isFinite(world.y) || !Float.isFinite(world.z)) return false;
		out3[0] = world.x;
		out3[1] = world.y;
		out3[2] = world.z;
		return true;
	}

	/**
	 * Projects a 3D world position {@code (wx, wy, wz)} into top-down logical viewport coordinates
	 * {@code [logicalX, logicalY, depth01]}.
	 *
	 * @param wx
	 *            world X coordinate
	 * @param wy
	 *            world Y coordinate
	 * @param wz
	 *            world Z coordinate
	 * @param outLogical3
	 *            output array receiving {@code [logicalX, logicalY, depth01]} (length >= 3)
	 * @return {@code true} if the point is in front of the camera ({@code w > 0}) and projected cleanly
	 */
	public boolean project(final float wx, final float wy, final float wz, final float[] outLogical3) {
		if (outLogical3 == null || outLogical3.length < 3 || viewProj16 == null || viewProj16.length < 16
				|| logicalWidth <= 0 || logicalHeight <= 0) {
			return false;
		}
		final Vector4f clip = new Matrix4f().set(viewProj16).transform(new Vector4f(wx, wy, wz, 1.0f));
		if (clip.w <= 0.0f || !Float.isFinite(clip.w)) return false;
		final float invW = 1.0f / clip.w;
		final float ndcX = clip.x * invW;
		final float ndcY = clip.y * invW;
		final float ndcZ = clip.z * invW;
		final float lx = (ndcX + 1.0f) * 0.5f * logicalWidth;
		final float ly = (1.0f - ndcY) * 0.5f * logicalHeight;
		final float depth01 = (ndcZ + 1.0f) * 0.5f;
		if (!Float.isFinite(lx) || !Float.isFinite(ly) || !Float.isFinite(depth01)) return false;
		outLogical3[0] = lx;
		outLogical3[1] = ly;
		outLogical3[2] = depth01;
		return true;
	}
}
