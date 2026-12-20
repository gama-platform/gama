
/*******************************************************************************************************
 *
 * AbstractObject.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.scene;

import java.awt.image.BufferedImage;
import java.util.Arrays;

import gama.api.types.geometry.IPoint;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.IDrawingAttributes.DrawerType;
import gama.api.utils.interfaces.IDisposable;
import gama.api.utils.interfaces.IImageProvider;
import gama.ui.display.opengl.IOpenGL;

/**
 * The Class AbstractObject.
 *
 * @param <T>
 *            the generic type
 * @param <ATT>
 *            the generic type
 */
public abstract class AbstractObject<T, ATT extends IDrawingAttributes> implements IDisposable {

	/** The attributes. */
	private final ATT attributes;

	/** The textures. */
	protected final int[] textures;

	/** The object. */
	protected final T object;

	/** The type. */
	public final DrawerType type;

	/**
	 * Instantiates a new abstract object.
	 *
	 * @param object
	 *            the object
	 * @param attributes
	 *            the attributes
	 * @param type
	 *            the type
	 */
	public AbstractObject(final T object, final ATT attributes, final DrawerType type) {
		this.object = object;
		this.type = type;
		this.attributes = attributes;
		if (attributes.getTextures() != null) {
			textures = new int[attributes.getTextures().size()];
			Arrays.fill(textures, IOpenGL.NO_TEXTURE);
		} else {
			textures = null;
		}
	}

	@Override
	public void dispose() {}

	/**
	 * Gets the object.
	 *
	 * @return the object
	 */
	public T getObject() { return object; }

	public double getGeometryScale() { return 1d; }

	public gama.api.utils.geometry.IEnvelope getEnvelope(final IOpenGL gl) {
		return gl.getEnvelopeFor(getObject());
	}

	/**
	 * Returns the id of the texture at index 1
	 *
	 * @param gl
	 * @return the id of the texture or Integer.MAX_VALUE if none is defined
	 */
	public int getAlternateTexture(final IOpenGL gl) {
		return getTexture(gl, 1);
	}

	/**
	 * Returns the id of the texture at index 0
	 *
	 * @param gl
	 * @return the id of the texture or Integer.MAX_VALUE if none is defined
	 */
	public int getPrimaryTexture(final IOpenGL gl) {
		return getTexture(gl, 0);
	}

	/**
	 * Gets the texture.
	 *
	 * @param gl
	 *            the gl
	 * @param order
	 *            the order
	 * @return the texture
	 */
	private int getTexture(final IOpenGL gl, final int order) {
		if (textures == null || order < 0 || order > textures.length - 1) return IOpenGL.NO_TEXTURE;
		final var sources = getAttributes().getTextures();
		if (sources != null && order < sources.size()
				&& sources.get(order) instanceof gama.api.ui.displays.PixelDrawing pixels) {
			// Fast path: upload the drawing's raw pixels straight into a same-sized GPU texture
			// instead of allocating a BufferedImage per frame just to copy its pixels back out.
			textures[order] = gl.getTextureId(pixels);
			return textures[order];
		}
		if (sources != null && order < sources.size() && sources.get(order) instanceof BufferedImage image) {
			// Image textures are refreshed per scene update; never reuse a stale or recycled GPU ID.
			textures[order] = gl.getTextureId(image);
			return textures[order];
		}
		if (isAnimated() || textures[order] == IOpenGL.NO_TEXTURE) {
			Object obj = null;
			try {
				obj = getAttributes().getTextures().get(order);
			} catch (final IndexOutOfBoundsException e) {// do nothing. Can arrive in the new shader architecture
			}
			if (obj instanceof IImageProvider im) {
				final IDrawingAttributes fd = getAttributes();
				textures[order] = gl.getTextureId(im, fd.useCache());
			} else if (obj instanceof BufferedImage im) { textures[order] = gl.getTextureId(im); }
		}
		return textures[order];
	}

	/**
	 * Loads this object's textures and reports whether all image textures are available.
	 *
	 * @param gl
	 *            the rendering backend
	 * @return true if every image texture is available
	 */
	public boolean areTexturesAvailable(final IOpenGL gl) {
		if (textures == null) return true;
		final var objectTextures = getAttributes().getTextures();
		if (objectTextures == null) return true;
		for (int i = 0; i < textures.length && i < objectTextures.size(); i++) {
			final Object texture = objectTextures.get(i);
			if ((texture instanceof IImageProvider || texture instanceof BufferedImage)
					&& getTexture(gl, i) == IOpenGL.NO_TEXTURE)
				return false;
		}
		return true;
	}

	/**
	 * Checks if is animated.
	 *
	 * @return true, if is animated
	 */
	protected boolean isAnimated() { return getAttributes().isAnimated(); }

	/**
	 * Checks if is textured.
	 *
	 * @return true, if is textured
	 */
	public boolean isTextured() { return textures != null && textures.length > 0; }

	/**
	 * Checks if is filled.
	 *
	 * @return true, if is filled
	 */
	public boolean isFilled() { return !getAttributes().isEmpty(); }

	/**
	 * Gets the attributes.
	 *
	 * @return the attributes
	 */
	public ATT getAttributes() { return attributes; }

	/**
	 * Gets the translation into.
	 *
	 * @param p
	 *            the p
	 * @return the translation into
	 */
	public void getTranslationInto(final IPoint p) {
		final var explicitLocation = getAttributes().getLocation();
		if (explicitLocation == null) {
			p.setLocation(0, 0, 0);
		} else {
			p.setLocation(explicitLocation);
		}
	}

	/**
	 * Gets the translation for rotation into.
	 *
	 * @param p
	 *            the p
	 * @return the translation for rotation into
	 */
	public void getTranslationForRotationInto(final IPoint p) {
		getTranslationInto(p);
	}

	/**
	 * Gets the translation for scaling into.
	 *
	 * @param p
	 *            the p
	 * @return the translation for scaling into
	 */
	public void getTranslationForScalingInto(final IPoint p) {
		p.setLocation(0, 0, 0);
	}

	/**
	 * Checks if is bordered.
	 *
	 * @return true, if is bordered
	 */
	public boolean isBordered() { return getAttributes().getBorder() != null; }

}
