/*******************************************************************************************************
 *
 * ImageCache.java, in gama.extension.image, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2025 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.image;

import java.awt.image.BufferedImage;
import java.awt.image.renderable.ParameterBlock;
import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.event.IIOReadProgressListener;
import javax.imageio.stream.ImageInputStream;
import javax.media.jai.JAI;
import javax.media.jai.RenderedOp;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.sun.media.jai.codec.FileSeekableStream;

import gama.api.runtime.scope.IScope;
import gama.core.outputs.display.AbstractDisplayGraphics;
import gama.dev.DEBUG;
import gama.extension.image.gif.GifImageContainer;

/**
 * The Class ImageCache.
 */
public class ImageCache {

	static {
		DEBUG.OFF();
	}

	/** The no image. */
	private static BufferedImage NO_IMAGE;

	/** The cache. */
	private final Cache<String, BufferedImage> cache = CacheBuilder.newBuilder().expireAfterAccess(10, TimeUnit.SECONDS)
			.removalListener(notification -> ((BufferedImage) notification.getValue()).flush()).build();

	/** The gif cache. */
	private final Cache<String, GifImageContainer> gifCache =
			CacheBuilder.newBuilder().expireAfterAccess(10, TimeUnit.SECONDS)
					.removalListener(notification -> ((GifImageContainer) notification.getValue()).dispose()).build();

	/**
	 * Gets the no image.
	 *
	 * @return the no image
	 */
	public static BufferedImage getNoImage() {
		if (NO_IMAGE == null) { NO_IMAGE = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB); }
		return NO_IMAGE;
	}

	/** The Constant tiffExt. */
	private static final Set<String> tiffExt = Set.of(".tiff", ".tif", ".TIF", ".TIFF");

	/** The Constant gifExt. */
	private static final Set<String> gifExt = Set.of(".gif", ".GIF");

	/** The instance. */
	private static ImageCache instance = new ImageCache();

	/**
	 * Gets the single instance of ImageCache.
	 *
	 * @return single instance of ImageCache
	 */
	public static ImageCache getInstance() { return instance; }

	/**
	 * Instantiates a new image utils.
	 */
	private ImageCache() {}

	/**
	 * fileName is supposed to be already absolute, and to have been checked before, as the calls come from GamaFile
	 *
	 * @param scope
	 * @param fileName
	 * @param useCache
	 * @param extension
	 * @return
	 * @throws IOException
	 */
	public BufferedImage getImageFromFile(final IScope scope, final String fileName, final boolean useCache,
			final IIOReadProgressListener listener, final String extension) {
		return getImageFromFile(scope, fileName, useCache, listener, extension, true);
	}

	public BufferedImage getImageFromFile(final IScope scope, final String fileName, final boolean useCache,
			final IIOReadProgressListener listener, final String extension, final boolean animated) {
		if (useCache) {
			final BufferedImage image = cache.getIfPresent(fileName);
			if (image != null) return image;
			final GifImageContainer gif = gifCache.getIfPresent(fileName);
			if (gif != null) return animated ? gif.getImage() : gif.getFrame(0);
		}
		final File f = new File(fileName);
		final BufferedImage result = getImageFromFile(f, useCache, listener, extension, animated);
		return result == getNoImage() ? null : result;
	}

	/**
	 * Gets the frame count.
	 *
	 * @param path
	 *            the path
	 * @return the frame count
	 */
	public int getFrameCount(final String path) {
		final GifImageContainer gif = gifCache.getIfPresent(path);
		if (gif == null) return 1;
		return gif.getFrameCount();
	}

	/**
	 * Private read from file.
	 *
	 * @param file
	 *            the file
	 * @param forOpenGL
	 *            the for open GL
	 * @param listener
	 *            the listener
	 * @param extension
	 *            the optional extension
	 *
	 * @return the buffered image
	 * @throws IOException
	 *             Signals that an I/O exception has occurred.
	 */
	private BufferedImage privateReadFromFile(final File file, final IIOReadProgressListener listener,
			final String extension) throws IOException {
		// DEBUG.OUT("READING " + file.getName());
		BufferedImage result = getNoImage();
		if (file == null) return result;
		final String name = file.getName();
		String ext = "";
		if (name.contains(".")) { ext = name.substring(file.getName().lastIndexOf('.')); }
		if (tiffExt.contains(ext)) {
			try (FileSeekableStream stream = new FileSeekableStream(file.getAbsolutePath())) {
				/**
				 * AD TODO : decodeParam is not used ...
				 */
				// final TIFFDecodeParam decodeParam = new TIFFDecodeParam();
				// decodeParam.setDecodePaletteAsShorts(true);
				final ParameterBlock params = new ParameterBlock();
				params.add(stream);
				final RenderedOp image1 = JAI.create("tiff", params);
				return image1.getAsBufferedImage();
			}
		}
		if (gifExt.contains(ext)) {
			final GifImageContainer d = new GifImageContainer();
			d.read(java.nio.file.Files.newInputStream(file.toPath()));
			return d.getImage();
		}

		try {
			result = AbstractDisplayGraphics.toCompatibleImage(ioRead(file, listener, extension));
		} catch (final Exception e) {
			return getNoImage();
		}
		return result;
	}

	/**
	 * Io read.
	 *
	 * @param file
	 *            the file
	 * @param listener
	 *            the listener
	 * @return the buffered image
	 * @throws IOException
	 *             Signals that an I/O exception has occurred.
	 */
	private BufferedImage ioRead(final File file, final IIOReadProgressListener listener, final String extension)
			throws IOException {
		try (ImageInputStream input = ImageIO.createImageInputStream(file)) {
			if (input == null) throw new IOException("Cannot open image file: " + file);
			// Downloaded files can have extensionless or misleading cache names: when no usable extension is
			// given, detect the format from the contents.
			final String suffix = extension == null ? "" : extension.strip().replaceFirst("^\\.", "");
			Iterator<ImageReader> readers =
					suffix.isEmpty() ? ImageIO.getImageReaders(input) : ImageIO.getImageReadersBySuffix(suffix);
			if (!readers.hasNext() && !suffix.isEmpty()) { readers = ImageIO.getImageReaders(input); }
			if (!readers.hasNext()) throw new IOException("No image reader recognizes the format of: " + file);
			final ImageReader reader = readers.next();
			try {
				reader.setInput(input, false);
				if (listener != null) { reader.addIIOReadProgressListener(listener); }
				return reader.read(0);
			} finally {
				reader.dispose();
			}
		}
	}

	/**
	 * Private read gif from file.
	 *
	 * @param file
	 *            the file
	 * @return the gif decoder
	 * @throws IOException
	 *             Signals that an I/O exception has occurred.
	 */
	private GifImageContainer privateReadGifFromFile(final File file) throws IOException {
		final GifImageContainer d = new GifImageContainer();
		d.read(java.nio.file.Files.newInputStream(file.toPath()));
		return d;
	}

	/**
	 * Gets the image from file.
	 *
	 * @param file
	 *            the file
	 * @param useCache
	 *            the use cache
	 * @param forOpenGL
	 *            the for open GL
	 * @param listener
	 *            the listener
	 * @param extension
	 *            the optional extension
	 * @return the image from file
	 */
	public BufferedImage getImageFromFile(final File file, final boolean useCache,
			final IIOReadProgressListener listener, final String extension) {
		return getImageFromFile(file, useCache, listener, extension, true);
	}

	public BufferedImage getImageFromFile(final File file, final boolean useCache,
			final IIOReadProgressListener listener, final String extension, final boolean animated) {
		final BufferedImage image;
		String name, ext = "";
		try {
			name = file.getName();
			if (name.contains(".")) { ext = name.substring(file.getName().lastIndexOf('.')); }
			if (gifExt.contains(ext)) {
				final GifImageContainer gif = useCache
						? gifCache.get(file.getAbsolutePath(), () -> privateReadGifFromFile(file))
						: privateReadGifFromFile(file);
				image = animated ? gif.getImage() : gif.getFrame(0);
			} else if (useCache) {
				image = cache.get(file.getAbsolutePath(), () -> privateReadFromFile(file, listener, extension));
			} else {
				image = privateReadFromFile(file, listener, extension);
			}
			return image == getNoImage() ? null : image;
		} catch (final ExecutionException | IOException e) {
			e.printStackTrace();
		}
		return null;
	}

	/**
	 * Clear cache.
	 *
	 * @param pathName
	 *            the path name
	 */
	public void clearCache(final String pathName) {
		cache.invalidate(pathName);
	}

	/**
	 * Force cache image.
	 *
	 * @param im
	 *            the im
	 * @param filename
	 *            the filename
	 */
	public void forceCacheImage(final BufferedImage im, final String filename) {
		cache.put(filename, im);
	}

	/**
	 * Contains entry.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param key
	 *            the key
	 * @return true, if successful
	 * @date 16 juil. 2023
	 */
	public boolean containsEntry(final String key) {
		return cache.asMap().containsKey(key);
	}

	/**
	 * Gets the image.
	 *
	 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
	 * @param key
	 *            the key
	 * @return the image
	 * @date 16 juil. 2023
	 */
	public BufferedImage getImage(final String key) {
		return cache.getIfPresent(key);
	}

}
