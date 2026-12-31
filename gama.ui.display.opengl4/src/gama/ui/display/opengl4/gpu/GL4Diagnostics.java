/*******************************************************************************************************
 *
 * GL4Diagnostics.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.gpu;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import gama.api.utils.prefs.GamaPreferences;
import gama.dev.DEBUG;

/**
 * Per-engine GL-thread diagnostics for the standalone OpenGL 4.1 Core renderer, gated by
 * {@link GamaPreferences.Experimental#OPENGL_DIAGNOSTICS} and logging aggregated metrics every 5 seconds.
 */
public final class GL4Diagnostics {

	/** Rendering pass categories tracked per frame. */
	public enum PassKind {
		SHADOW,
		OPAQUE,
		INSTANCED,
		POLYLINE,
		SDF,
		FIELD,
		TEXT,
		TRANSPARENT,
		PICKING
	}

	private static final long REPORT_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

	private volatile boolean enabled;
	private long intervalStart;
	private long frameStart;

	private long frames;
	private long frameNanos;
	private final AtomicLong encodeNanos = new AtomicLong();

	private long shadowDraws;
	private long opaqueDraws;
	private long instancedDraws;
	private long totalInstances;
	private long polylineDraws;
	private long sdfDraws;
	private long fieldDraws;
	private long textDraws;
	private long transparentDraws;
	private long pickingPasses;

	private long arenaBytesUsed;
	private long arenaBytesCapacity;
	private long streamingBytesUploaded;
	private int textureCount;
	private int meshCount;

	/**
	 * Marks the start of a GL frame and refreshes whether diagnostics collection is enabled.
	 */
	public void beginFrame() {
		enabled = GamaPreferences.Experimental.OPENGL_DIAGNOSTICS.getValue();
		if (!enabled) {
			intervalStart = 0;
			frameStart = 0;
			return;
		}
		frameStart = System.nanoTime();
		if (intervalStart == 0) {
			intervalStart = frameStart;
		}
	}

	/**
	 * Returns whether diagnostics collection is active for the current frame.
	 *
	 * @return {@code true} when {@link GamaPreferences.Experimental#OPENGL_DIAGNOSTICS} is enabled
	 */
	public boolean isEnabled() { return enabled; }

	/**
	 * Records a draw submission for the specified pass.
	 *
	 * @param pass
	 *            render pass category
	 * @param instances
	 *            number of instances submitted (used when {@code pass == PassKind.INSTANCED})
	 */
	public void recordDraw(final PassKind pass, final int instances) {
		if (!enabled || pass == null) return;
		switch (pass) {
			case SHADOW -> shadowDraws++;
			case OPAQUE -> opaqueDraws++;
			case INSTANCED -> {
				instancedDraws++;
				if (instances > 0) {
					totalInstances += instances;
				}
			}
			case POLYLINE -> polylineDraws++;
			case SDF -> sdfDraws++;
			case FIELD -> fieldDraws++;
			case TEXT -> textDraws++;
			case TRANSPARENT -> transparentDraws++;
			case PICKING -> pickingPasses++;
		}
	}

	/** Records a picking pass execution. */
	public void recordPickingPass() {
		if (enabled) {
			pickingPasses++;
		}
	}

	/**
	 * Records current static GPU arena occupancy.
	 *
	 * @param used
	 *            bytes currently allocated in the arena
	 * @param capacity
	 *            total arena byte capacity
	 */
	public void recordArenaStats(final long used, final long capacity) {
		if (!enabled) return;
		arenaBytesUsed = used;
		arenaBytesCapacity = capacity;
	}

	/**
	 * Accumulates bytes uploaded into streaming buffers during this interval.
	 *
	 * @param bytes
	 *            number of bytes uploaded
	 */
	public void recordStreamingUpload(final long bytes) {
		if (enabled && bytes > 0) {
			streamingBytesUploaded += bytes;
		}
	}

	/**
	 * Records resident mesh and texture counts.
	 *
	 * @param meshes
	 *            active GPU mesh count
	 * @param textures
	 *            active GPU texture count
	 */
	public void recordAssetCounts(final int meshes, final int textures) {
		if (!enabled) return;
		meshCount = meshes;
		textureCount = textures;
	}

	/**
	 * Accumulates CPU scene-encoding duration from the simulation/producer thread.
	 *
	 * @param nanos
	 *            elapsed encoding time in nanoseconds
	 */
	public void recordEncodeNanos(final long nanos) {
		if (enabled && nanos > 0) {
			encodeNanos.addAndGet(nanos);
		}
	}

	/**
	 * Marks the end of a GL frame and emits a summary log entry every 5 seconds when enabled.
	 *
	 * @param displayName
	 *            human-readable display identifier
	 */
	public void endFrame(final String displayName) {
		if (!enabled) {
			reset();
			return;
		}
		final long now = System.nanoTime();
		if (frameStart != 0) {
			frameNanos += now - frameStart;
		}
		frames++;
		if (now - intervalStart < REPORT_INTERVAL_NANOS) return;

		final long encoded = encodeNanos.getAndSet(0L);
		final int softBudgetMb = GamaPreferences.Displays.OPENGL4_VRAM_BUDGET_MB.getValue();
		DEBUG.LOG(String.format(Locale.ROOT,
				"[OpenGL4 diagnostics] display=%s frames=%d CPU ms/frame: render=%.3f encode=%.3f "
						+ "draws/frame: shadow=%.1f opaque=%.1f instanced=%.1f (instances=%.1f) "
						+ "polyline=%.1f sdf=%.1f field=%.1f text=%.1f transparent=%.1f picking=%d; "
						+ "arena=%.2f/%.2f MiB (budget=%d MiB) streaming=%.3f MiB/frame assets: meshes=%d textures=%d",
				displayName, frames, millisPerFrame(frameNanos), millisPerFrame(encoded),
				(double) shadowDraws / frames, (double) opaqueDraws / frames, (double) instancedDraws / frames,
				(double) totalInstances / frames, (double) polylineDraws / frames, (double) sdfDraws / frames,
				(double) fieldDraws / frames, (double) textDraws / frames, (double) transparentDraws / frames,
				pickingPasses, arenaBytesUsed / (1024d * 1024d), arenaBytesCapacity / (1024d * 1024d), softBudgetMb,
				streamingBytesUploaded / (1024d * 1024d * frames), meshCount, textureCount));
		reset();
	}

	private double millisPerFrame(final long nanos) { return nanos / (1_000_000d * frames); }

	private void reset() {
		intervalStart = 0;
		frameStart = 0;
		frames = 0;
		frameNanos = 0;
		encodeNanos.set(0L);
		shadowDraws = 0;
		opaqueDraws = 0;
		instancedDraws = 0;
		totalInstances = 0;
		polylineDraws = 0;
		sdfDraws = 0;
		fieldDraws = 0;
		textDraws = 0;
		transparentDraws = 0;
		pickingPasses = 0;
		arenaBytesUsed = 0;
		arenaBytesCapacity = 0;
		streamingBytesUploaded = 0;
		textureCount = 0;
		meshCount = 0;
	}
}
