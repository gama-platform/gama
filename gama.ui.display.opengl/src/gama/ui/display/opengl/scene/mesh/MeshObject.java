/*******************************************************************************************************
 *
 * MeshObject.java, in gama.ui.display.opengl, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.ui.display.opengl.scene.mesh;

import gama.api.types.matrix.IField;
import gama.api.ui.layers.IDrawingAttributes;
import gama.api.ui.layers.IDrawingAttributes.DrawerType;
import gama.ui.display.opengl.scene.AbstractObject;

/**
 * The Class MeshObject.
 */
public class MeshObject extends AbstractObject<IField, IDrawingAttributes> {

	/** Optional identity key of the owning display layer so drawers can be cached across dynamic frame copies. */
	private final Object layerKey;

	/**
	 * Instantiates a new mesh object.
	 *
	 * @param dem
	 *            the dem
	 * @param attributes
	 *            the attributes
	 */
	public MeshObject(final IField dem, final IDrawingAttributes attributes) {
		this(dem, attributes, null);
	}

	/**
	 * Instantiates a new mesh object scoped to a display layer.
	 *
	 * @param dem
	 *            the dem
	 * @param attributes
	 *            the attributes
	 * @param layerKey
	 *            the owning layer identity key
	 */
	public MeshObject(final IField dem, final IDrawingAttributes attributes, final Object layerKey) {
		super(dem, attributes, DrawerType.MESH);
		this.layerKey = layerKey;
	}

	/**
	 * Gets the owning layer identity key, or {@code null} if unscoped.
	 *
	 * @return the layer key
	 */
	public Object getLayerKey() { return layerKey; }

}
