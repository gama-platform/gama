/*******************************************************************************************************
 *
 * ITextureCache.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.renderer.caches;

import java.awt.image.BufferedImage;

import com.jogamp.opengl.util.texture.Texture;

import gama.api.utils.interfaces.IImageProvider;

/**
 * The Interface ITextureCache.
 */
public interface ITextureCache {

	/**
	 * Initialize.
	 */
	default void initialize() {}

	/**
	 * Delete volatile textures.
	 */
	void deleteVolatileTextures();

	/**
	 * Dispose.
	 */
	void dispose();

	/**
	 * Processs.
	 *
	 * @param file
	 *            the file
	 */
	void processs(IImageProvider file);

	/**
	 * Process unloaded.
	 */
	void processUnloaded();

	/**
	 * Gets the texture.
	 *
	 * @param img
	 *            the img
	 * @return the texture
	 */
	Texture getTexture(BufferedImage img);

	/**
	 * Gets the texture.
	 *
	 * @param img
	 *            the img
	 * @param mipmap
	 *            the mipmap
	 * @return the texture
	 */
	default Texture getTexture(final BufferedImage img, final boolean mipmap) {
		return getTexture(img);
	}

	/**
	 * Ensure mipmaps.
	 *
	 * @param texture
	 *            the texture
	 */
	default void ensureMipmaps(final int texture) {}

	/**
	 * Gets the texture.
	 *
	 * @param file
	 *            the file
	 * @param isAnimated
	 *            the is animated
	 * @param useCache
	 *            the use cache
	 * @return the texture
	 */
	Texture getTexture(IImageProvider id, boolean isAnimated, boolean useCache);

	/**
	 * Gets or updates the texture for a pixel drawing, uploading its raw pixels directly and
	 * skipping the intermediate BufferedImage the generic path requires.
	 *
	 * @param pixels
	 *            the pixel drawing
	 * @param mipmap
	 *            whether mipmaps must be generated for the texture
	 * @return the texture, or null if it could not be built
	 */
	Texture getPixelTexture(gama.api.ui.displays.PixelDrawing pixels, boolean mipmap);

}