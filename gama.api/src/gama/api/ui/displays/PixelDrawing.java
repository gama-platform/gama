/*******************************************************************************************************
 *
 * PixelDrawing.java, in gama.api, is part of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.ui.displays;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

import gama.api.runtime.scope.IScope;
import gama.api.utils.interfaces.IImageProvider;

/** A packed-pixel snapshot. Image allocation/conversion is deferred until a renderer consumes it. */
public final class PixelDrawing implements IImageProvider {

	private static final AtomicLong IDS = new AtomicLong();
	private final String id = "display-pixels-" + IDS.incrementAndGet();
	private final int cols, rows;
	private final int[] pixels;
	private final double[] numericPixels;
	private BufferedImage image;

	public PixelDrawing(final int cols, final int rows, final int[] pixels) {
		this(cols, rows, pixels, true);
	}

	private PixelDrawing(final int cols, final int rows, final int[] pixels, final boolean copy) {
		if (cols <= 0 || rows <= 0 || pixels.length != Math.multiplyExact(cols, rows)) {
			throw new IllegalArgumentException("Invalid display pixel dimensions");
		}
		this.cols = cols;
		this.rows = rows;
		this.pixels = copy ? Arrays.copyOf(pixels, pixels.length) : pixels;
		numericPixels = null;
	}

	public PixelDrawing(final int cols, final int rows, final double[] pixels) {
		if (cols <= 0 || rows <= 0 || pixels.length != Math.multiplyExact(cols, rows)) {
			throw new IllegalArgumentException("Invalid display pixel dimensions");
		}
		this.cols = cols;
		this.rows = rows;
		this.pixels = null;
		numericPixels = Arrays.copyOf(pixels, pixels.length);
	}

	/**
	 * Wraps a freshly allocated, caller-owned ARGB pixel array without making a second copy. Callers must never
	 * mutate {@code pixels} after passing it to this factory.
	 */
	public static PixelDrawing wrapOwned(final int cols, final int rows, final int[] pixels) {
		return new PixelDrawing(cols, rows, pixels, false);
	}

	public static PixelDrawing fromImage(final BufferedImage image) {
		final int w = image.getWidth(), h = image.getHeight(), size = Math.multiplyExact(w, h);
		final var raster = image.getRaster();
		if (image.getType() == BufferedImage.TYPE_INT_ARGB && !image.isAlphaPremultiplied()
				&& raster.getDataBuffer() instanceof DataBufferInt data && data.getNumBanks() == 1
				&& raster.getSampleModel() instanceof java.awt.image.SinglePixelPackedSampleModel sample
				&& sample.getScanlineStride() == w && raster.getSampleModelTranslateX() == 0
				&& raster.getSampleModelTranslateY() == 0) {
			final int offset = data.getOffset();
			return new PixelDrawing(w, h, Arrays.copyOfRange(data.getData(), offset, offset + size), false);
		}
		return new PixelDrawing(w, h, image.getRGB(0, 0, w, h, null, 0, w), false);
	}

	/**
	 * Raw ARGB pixel storage of this drawing, or null when built from numeric values (see
	 * {@link #getNumericPixels()}). The returned array is the drawing's own storage and must not be
	 * modified by callers. The OpenGL texture fast path uploads it directly, skipping the
	 * intermediate {@link BufferedImage} that per-step pixel displays would otherwise allocate.
	 *
	 * @return the raw ARGB pixels, or null for numeric drawings
	 */
	public int[] getPixels() { return pixels; }

	/**
	 * Numeric pixel values of this drawing, or null when built from an int array (see
	 * {@link #getPixels()}). The returned array is the drawing's own storage and must not be
	 * modified by callers.
	 *
	 * @return the numeric pixels, or null for int-array drawings
	 */
	public double[] getNumericPixels() { return numericPixels; }

	@Override
	public String getId() { return id; }

	@Override
	public int getCols(final IScope scope) { return cols; }

	@Override
	public int getRows(final IScope scope) { return rows; }

	private static final int[] ARGB_BAND_MASKS = { 0x00ff0000, 0x0000ff00, 0x000000ff, 0xff000000 };

	@Override
	public synchronized BufferedImage getImage(final IScope scope, final boolean useCache) {
		if (image == null) {
			if (pixels != null) {
				// PixelDrawing's int[] is immutable: wrap it directly in a TYPE_INT_ARGB BufferedImage without
				// allocating or copying a second pixel buffer.
				final DataBufferInt db = new DataBufferInt(pixels, pixels.length);
				final var raster = Raster.createPackedRaster(db, cols, rows, cols, ARGB_BAND_MASKS, null);
				image = new BufferedImage(ColorModel.getRGBdefault(), raster, false, null);
			} else {
				image = new BufferedImage(cols, rows, BufferedImage.TYPE_INT_ARGB);
				final int[] dst = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
				for (int i = 0; i < dst.length; i++) { dst[i] = (int) numericPixels[i]; }
			}
		}
		return image;
	}

	@Override
	public boolean isAnimated() { return true; } // Scene-local GPU texture IDs must be rebound after retirement.
}
