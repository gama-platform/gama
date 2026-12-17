/*******************************************************************************************************
 *
 * GamaDXFFile.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.dxf;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.kabeja.dxf.DXFArc;
import org.kabeja.dxf.DXFBlock;
import org.kabeja.dxf.DXFCircle;
import org.kabeja.dxf.DXFDocument;
import org.kabeja.dxf.DXFEntity;
import org.kabeja.dxf.DXFLayer;
import org.kabeja.dxf.DXFLine;
import org.kabeja.dxf.DXFPolyline;
import org.kabeja.dxf.DXFSolid;
import org.kabeja.dxf.DXFVertex;
import org.kabeja.parser.DXFParser;
import org.kabeja.parser.Parser;
import org.kabeja.parser.ParserBuilder;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.file;
import gama.annotations.support.IConcept;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.GamaShapeFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.geometry.IShape;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.utils.geometry.GamaEnvelopeFactory;
import gama.api.utils.geometry.IEnvelope;
import gama.core.util.file.GamaGeometryFile;
import gama.gaml.operators.spatial.SpatialCreation;
import gama.gaml.operators.spatial.SpatialTransformations;

/**
 * Written by drogoul Modified on 13 nov. 2011
 *
 * @todo Description
 *
 */
@file (
		name = "dxf",
		extensions = { "dxf" },
		buffer_type = IType.LIST,
		buffer_content = IType.GEOMETRY,
		buffer_index = IType.INT,
		concept = { "dxf", IConcept.FILE },
		doc = @doc ("DXF files are 2D geometrical files. The internal representation is a list of geometries"))
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class GamaDXFFile extends GamaGeometryFile {

	/** The size. */
	IPoint size;

	/** The unit. */
	Double unit;

	/** The x t. */
	double x_t;

	/** The y t. */
	double y_t;

	/** The Constant QUARTER_CIRCLE_ANGLE. */
	protected static final double QUARTER_CIRCLE_ANGLE = Math.tan(0.39269908169872414D);

	/**
	 * Instantiates a new gama DXF file.
	 *
	 * @param scope
	 *            the scope
	 * @param pathName
	 *            the path name
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@doc (
			value = "This file constructor allows to read a dxf (.dxf) file",
			examples = { @example (
					value = "file f <- dxf_file(\"file.dxf\");",
					isExecutable = false) })
	public GamaDXFFile(final IScope scope, final String pathName) throws GamaRuntimeException {
		super(scope, pathName);
	}

	/**
	 * Instantiates a new gama DXF file.
	 *
	 * @param scope
	 *            the scope
	 * @param pathName
	 *            the path name
	 * @param unit
	 *            the unit
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@doc (
			value = "This file constructor allows to read a dxf (.dxf) file and specify the unit (meter by default)",
			examples = { @example (
					value = "file f <- dxf_file(\"file.dxf\",#m);",
					isExecutable = false) })
	public GamaDXFFile(final IScope scope, final String pathName, final Double unit) throws GamaRuntimeException {
		super(scope, pathName);
		if (unit <= 0) throw GamaRuntimeException.error("the unit given has to be higher than 0", scope);
		this.unit = unit;
	}

	@Override
	protected IShape buildGeometry(final IScope scope) {
		return GamaShapeFactory.geometriesToGeometry(scope, getBuffer());
	}

	@Override
	public IList<String> getAttributes(final IScope scope) {
		// TODO are there attributes ?
		return GamaListFactory.getEmptyList();
	}

	/**
	 * Creates the polyline.
	 *
	 * @param scope
	 *            the scope
	 * @param pts
	 *            the pts
	 * @return the i shape
	 */
	public IShape createPolyline(final IScope scope, final IList pts) {
		if (pts.isEmpty()) return null;
		final IShape shape = GamaShapeFactory.buildPolyline(pts);
		if (shape != null) {
			if (size != null) return SpatialTransformations.scaled_to(scope, shape, size);
			return shape;
		}
		return null;
	}

	/**
	 * Creates the polygon.
	 *
	 * @param scope
	 *            the scope
	 * @param pts
	 *            the pts
	 * @return the i shape
	 */
	public IShape createPolygon(final IScope scope, final IList pts) {
		if (pts.isEmpty()) return null;
		final IShape shape = GamaShapeFactory.buildPolygon(pts);
		if (shape != null) {
			if (size != null) return SpatialTransformations.scaled_to(scope, shape, size);
			return shape;
		}
		return null;
	}

	/**
	 * Creates the circle.
	 *
	 * @param scope
	 *            the scope
	 * @param location
	 *            the location
	 * @param radius
	 *            the radius
	 * @return the i shape
	 */
	public IShape createCircle(final IScope scope, final IPoint location, final double radius) {
		IShape shape = GamaShapeFactory.buildCircle(radius, location).getExteriorRing(scope);
		if (shape != null) {
			if (size != null) return SpatialTransformations.scaled_to(scope, shape, size);
			return shape;
		}
		return null;
	}

	/**
	 * Manage obj.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape manageObj(final IScope scope, final DXFSolid obj) {
		if (obj == null) return null;
		final IList list = GamaListFactory.create(Types.POINT);
		list.add(GamaPointFactory.create(obj.getPoint1().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getPoint1().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getPoint1().getZ() * (unit == null ? 1 : unit)));
		list.add(GamaPointFactory.create(obj.getPoint2().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getPoint2().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getPoint2().getZ() * (unit == null ? 1 : unit)));
		list.add(GamaPointFactory.create(obj.getPoint3().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getPoint3().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getPoint3().getZ() * (unit == null ? 1 : unit)));
		list.add(GamaPointFactory.create(obj.getPoint4().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getPoint4().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getPoint4().getZ() * (unit == null ? 1 : unit)));

		return createPolygon(scope, list);
	}

	/**
	 * Manage obj.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape manageObj(final IScope scope, final DXFCircle obj) {
		if (obj == null) return null;
		final IPoint pt = GamaPointFactory.create(obj.getCenterPoint().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getCenterPoint().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getCenterPoint().getZ() * (unit == null ? 1 : unit));
		return createCircle(scope, pt, obj.getRadius() * (unit == null ? 1 : unit));
	}

	/**
	 * Manage obj.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape manageObj(final IScope scope, final DXFLine obj) {
		if (obj == null) return null;
		final IList list = GamaListFactory.create(Types.POINT);
		list.add(GamaPointFactory.create(obj.getStartPoint().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getStartPoint().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getStartPoint().getZ() * (unit == null ? 1 : unit)));
		list.add(GamaPointFactory.create(obj.getEndPoint().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getEndPoint().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getEndPoint().getZ() * (unit == null ? 1 : unit)));
		return createPolyline(scope, list);
	}

	/**
	 * Manage obj.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape manageObj(final IScope scope, final DXFArc obj) {
		if (obj == null) return null;
		final IList list = GamaListFactory.create(Types.POINT);
		list.add(GamaPointFactory.create(obj.getStartPoint().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getStartPoint().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getStartPoint().getZ() * (unit == null ? 1 : unit)));
		list.add(GamaPointFactory.create(obj.getEndPoint().getX() * (unit == null ? 1 : unit) - x_t,
				obj.getEndPoint().getY() * (unit == null ? 1 : unit) - y_t,
				obj.getEndPoint().getZ() * (unit == null ? 1 : unit)));
		return createPolyline(scope, list);
	}

	/**
	 * To gama point.
	 *
	 * @param v
	 *            the v
	 * @return the gama point
	 */
	public IPoint toGamaPoint(final DXFVertex v) {
		return GamaPointFactory.create(v.getPoint().getX(), v.getPoint().getY(), v.getPoint().getZ());
	}

	/**
	 * Adds the to lists.
	 *
	 * @param scope
	 *            the scope
	 * @param pline
	 *            the pline
	 * @param start
	 *            the start
	 * @param end
	 *            the end
	 * @param list
	 *            the list
	 */
	protected void addToLists(final IScope scope, final DXFPolyline pline, final DXFVertex start, final DXFVertex end,
			final IList list) {
		IList<IPoint> locs = GamaListFactory.create(Types.POINT);
		locs.add(GamaPointFactory.create(start.getPoint().getX(), start.getPoint().getY(), start.getPoint().getZ()));
		// calculte the height
		IPoint startPt = toGamaPoint(start);
		IPoint endPt = toGamaPoint(end);
		if (start.getBulge() == 0) {
			list.add(startPt);
			list.add(endPt);

		} else {
			double l = startPt.distance(endPt);

			double s = start.getBulge() * l / 2;

			IShape c = SpatialCreation.ellipticalArc(scope, startPt, endPt, s, 20);
			list.addAll(c.getPoints());
		}

	}

	/**
	 * Gets the points.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the points
	 */
	public IList<IPoint> getPoints(final IScope scope, final DXFPolyline obj) {
		IList<IPoint> list = GamaListFactory.create(Types.POINT);

		Iterator i = obj.getVertexIterator();

		if (i.hasNext()) {
			DXFVertex last;
			DXFVertex first;
			DXFVertex v = null;

			last = first = (DXFVertex) i.next();
			list.add(GamaPointFactory.create(last.getPoint().getX(), last.getPoint().getY(), last.getPoint().getZ()));

			while (i.hasNext()) {
				v = (DXFVertex) i.next();
				addToLists(scope, obj, last, v, list);
				last = v;
			}

			if (v != null && v.getBulge() != 0.0) { addToLists(scope, obj, v, first, list); }

		}

		boolean change = true;
		while (change) {
			change = false;
			for (int k = 0; k < list.size() - 1; k++) {
				IPoint pt1 = list.get(k);
				IPoint pt2 = list.get(k + 1);
				if (pt1.euclidianDistanceTo(pt2) < 0.000001) {
					list.remove(k + 1);
					change = true;
					break;
				}
			}
		}

		return list;
	}

	/**
	 * Manage obj.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape manageObj(final IScope scope, final DXFPolyline obj) {
		if (obj == null) return null;
		IList<IPoint> list_ = getPoints(scope, obj);

		final IPoint pt = list_.get(list_.size() - 1);
		if (pt.getX() == 0 && pt.getY() == 0 && pt.getZ() == 0) { list_.remove(pt); }

		IList<IPoint> list = GamaListFactory.create(Types.POINT);

		for (IPoint p : list_) {
			list.add(GamaPointFactory.create(p.getX() * (unit == null ? 1 : unit) - x_t,
					p.getY() * (unit == null ? 1 : unit) - y_t, p.getZ() * (unit == null ? 1 : unit)));
		}

		if (list.size() < 2) return null;
		if (obj.isClosed() && list.get(0) != list.get(list.size() - 1)) { list.add(list.firstValue(scope)); }
		return createPolyline(scope, list);
	}

	/**
	 * Define geom.
	 *
	 * @param scope
	 *            the scope
	 * @param obj
	 *            the obj
	 * @return the i shape
	 */
	public IShape defineGeom(final IScope scope, final Object obj) {

		if (obj != null) {
			if (obj instanceof DXFArc) return manageObj(scope, (DXFArc) obj);
			if (obj instanceof DXFLine) return manageObj(scope, (DXFLine) obj);
			if (obj instanceof DXFPolyline) return manageObj(scope, (DXFPolyline) obj);
			if (obj instanceof DXFSolid) return manageObj(scope, (DXFSolid) obj);
			if (obj instanceof DXFCircle) return manageObj(scope, (DXFCircle) obj);

		}

		return null;
	}

	/**
	 * Fill buffer.
	 *
	 * @param scope
	 *            the scope
	 * @param doc
	 *            the doc
	 */
	protected void fillBuffer(final IScope scope, final DXFDocument doc) {
		final IList<IShape> geoms = GamaListFactory.create(Types.GEOMETRY);
		final double xmax = (doc.getBounds().getMaximumX() - doc.getBounds().getMinimumX()) * (unit == null ? 1 : unit);
		final double ymax = (doc.getBounds().getMaximumY() - doc.getBounds().getMinimumY()) * (unit == null ? 1 : unit);

		final IShape env = GamaShapeFactory.buildPolygon(GamaListFactory.wrap(Types.POINT,
				GamaPointFactory.create(0, 0), GamaPointFactory.create(xmax, 0), GamaPointFactory.create(xmax, ymax),
				GamaPointFactory.create(0, ymax), GamaPointFactory.create(0, 0)));
		final Iterator it = doc.getDXFLayerIterator();
		final List<IShape> entities = new ArrayList<>();
		while (it.hasNext()) {
			final DXFLayer layer = (DXFLayer) it.next();
			final Iterator ittype = layer.getDXFEntityTypeIterator();
			while (ittype.hasNext()) {
				final String entityType = (String) ittype.next();
				final List<DXFEntity> entity_list = layer.getDXFEntities(entityType);
				for (final DXFEntity obj : entity_list) {
					final IShape g = defineGeom(scope, obj);
					if (g != null && g.intersects(env)) {
						if (entities.contains(g)) { continue; }
						entities.add(g);

						g.setAttribute(scope, "layer", obj.getLayerName());
						g.setAttribute(scope, "id", obj.getID());
						g.setAttribute(scope, "scale_factor", obj.getLinetypeScaleFactor());
						g.setAttribute(scope, "thickness", obj.getThickness());
						g.setAttribute(scope, "is_visible", obj.isVisibile());
						g.setAttribute(scope, "is_omit", obj.isOmitLineType());
						g.setAttribute(scope, "color_index", obj.getColor());

						if (obj.getColorRGB() != null) {
							g.setAttribute(scope, "color", GamaColorFactory.createWithRGBA(obj.getColorRGB()[0],
									obj.getColorRGB()[1], obj.getColorRGB()[2], 255));
						}
						if (obj.getLineType() != null) { g.setAttribute(scope, "line_type", obj.getLineType()); }

						geoms.add(g);
					}
				}

			}
		}

		final Iterator itbl = doc.getDXFBlockIterator();
		while (itbl.hasNext()) {
			final DXFBlock block = (DXFBlock) itbl.next();
			final Iterator itent = block.getDXFEntitiesIterator();
			while (itent.hasNext()) {
				final DXFEntity obj = (DXFEntity) itent.next();
				final IShape g = defineGeom(scope, obj);
				if (g != null && g.intersects(env)) {
					if (entities.contains(g)) { continue; }
					entities.add(g);

					g.setAttribute(scope, "layer", obj.getLayerName());
					g.setAttribute(scope, "id", obj.getID());
					g.setAttribute(scope, "scale_factor", obj.getLinetypeScaleFactor());
					g.setAttribute(scope, "thickness", obj.getThickness());
					g.setAttribute(scope, "is_visible", obj.isVisibile());
					g.setAttribute(scope, "is_omit", obj.isOmitLineType());

					g.setAttribute(scope, "color_index", obj.getColor());

					if (obj.getColorRGB() != null) {
						g.setAttribute(scope, "color", GamaColorFactory.createWithRGBA(obj.getColorRGB()[0],
								obj.getColorRGB()[1], obj.getColorRGB()[2], 255));
					}
					if (obj.getLineType() != null) { g.setAttribute(scope, "line_type", obj.getLineType()); }

					geoms.add(g);
				}
			}
		}

		setBuffer(geoms);
	}

	@Override
	protected void fillBuffer(final IScope scope) throws GamaRuntimeException {
		if (getBuffer() != null) return;
		final Parser parser = ParserBuilder.createDefaultParser();
		try (InputStream in = new FileInputStream(getFile(scope))) {
			parser.parse(in, DXFParser.DEFAULT_ENCODING);

			// get the document and the layer
			final DXFDocument doc = parser.getDocument();
			x_t = doc.getBounds().getMinimumX() * (unit == null ? 1 : unit);
			y_t = doc.getBounds().getMinimumY() * (unit == null ? 1 : unit);

			fillBuffer(scope, doc);
		} catch (final Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	public IEnvelope computeEnvelope(final IScope scope) {
		final Parser parser = ParserBuilder.createDefaultParser();
		try (InputStream in = new FileInputStream(getFile(scope))) {

			// parse
			parser.parse(in, DXFParser.DEFAULT_ENCODING);

			// get the documnet and the layer
			final DXFDocument doc = parser.getDocument();
			return GamaEnvelopeFactory.of(0,
					(doc.getBounds().getMaximumX() - doc.getBounds().getMinimumX()) * (unit == null ? 1 : unit), 0,
					(doc.getBounds().getMaximumY() - doc.getBounds().getMinimumY()) * (unit == null ? 1 : unit));
		} catch (final Exception e) {

			e.printStackTrace();
			return null;
		}
	}
}
