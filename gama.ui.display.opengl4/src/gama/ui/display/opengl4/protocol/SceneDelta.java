/*******************************************************************************************************
 *
 * SceneDelta.java, in gama.ui.display.opengl4, is part of the source code of the GAMA modeling and simulation
 * platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl4.protocol;

/**
 * Pure-data incremental scene update published from the producer to the GPU engine.
 *
 * @param sequence
 *            monotonically increasing frame sequence number
 * @param clearAllLayers
 *            whether all previously cached GPU layers must be cleared before applying this delta
 * @param deletedLayerIds
 *            layer IDs removed since the previous frame
 * @param frame
 *            global frame rendering state
 * @param layers
 *            ordered active layer descriptors for the frame
 * @param changedPackets
 *            layer geometry/command packets to upload or append
 * @param assets
 *            mesh/texture upload or release commands
 * @param onRenderedCallback
 *            optional callback fired when this delta is rendered or superseded/cleared
 */
public record SceneDelta(long sequence, boolean clearAllLayers, int[] deletedLayerIds, FrameDescriptor frame,
		LayerDescriptor[] layers, LayerPacket[] changedPackets, AssetUpload[] assets, Runnable onRenderedCallback) {
}
