/*******************************************************************************************************
 *
 * ChartDataSeries.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.GamaColorFactory;
import gama.api.types.color.IColor;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;

/**
 * The Class ChartDataSeries.
 */
@SuppressWarnings ({ "rawtypes" })
public class ChartDataSeries {

	/** The cvalues. */
	final ArrayList<String> cvalues = new ArrayList<>(); // for categories

	/** The xvalues. */
	final DoubleList xvalues = new DoubleList(); // for xy charts

	/** The yvalues. */
	final DoubleList yvalues = new DoubleList();

	/** The svalues. */
	final DoubleList svalues = new DoubleList(); // for marker sizes or

	/** The xerrvaluesmax. */
	// 3d charts
	final DoubleList xerrvaluesmax = new DoubleList();

	/** The yerrvaluesmax. */
	final DoubleList yerrvaluesmax = new DoubleList();

	/** The xerrvaluesmin. */
	final DoubleList xerrvaluesmin = new DoubleList();

	/** The yerrvaluesmin. */
	final DoubleList yerrvaluesmin = new DoubleList();

	/** The mymedcolor. */
	IColor mycolor, mymincolor, mymedcolor;

	/** The mysource. */
	// HashMap<String,Object> serieParameters=new HashMap<String,Object>();
	ChartDataSource mysource;

	/** The mydataset. */
	ChartDataSet mydataset;

	/** The name. */
	String name;

	/** The series legend label. */
	String seriesLegend = null;

	/** The ongoing update. */
	boolean ongoing_update = false;

	/** The oldcvalues. */
	final ArrayList<String> oldcvalues = new ArrayList<>(); // for categories

	/** The oldxvalues. */
	final DoubleList oldxvalues = new DoubleList(); // for xy charts

	/** The index of this series in the parent chart dataset. */
	private int seriesIndex = -1;

	/** Monotonic counter incremented whenever {@link #clearValues} resets the series contents. */
	private long clearGeneration = 0L;

	public int getSeriesIndex() { return seriesIndex; }
	public void setSeriesIndex(final int index) { this.seriesIndex = index; }

	/** Returns the generation counter incremented on each {@link #clearValues(IScope)} call. */
	public long getClearGeneration() { return clearGeneration; }

	/** The oldyvalues. */
	final DoubleList oldyvalues = new DoubleList();

	/** The oldsvalues. */
	final DoubleList oldsvalues = new DoubleList(); // for marker sizes

	/**
	 * Checks if is ongoing update.
	 *
	 * @return true, if is ongoing update
	 */
	public boolean isOngoing_update() { return ongoing_update; }

	/**
	 * Gets the dataset.
	 *
	 * @return the dataset
	 */
	public ChartDataSet getDataset() { return mydataset; }

	/**
	 * Sets the dataset.
	 *
	 * @param mydataset
	 *            the new dataset
	 */
	public void setDataset(final ChartDataSet mydataset) { this.mydataset = mydataset; }

	/**
	 * Gets the name.
	 *
	 * @return the name
	 */
	public String getName() { return name; }

	/**
	 * Gets the mysource.
	 *
	 * @return the mysource
	 */
	public ChartDataSource getMysource() { return mysource; }

	/**
	 * Sets the mysource.
	 *
	 * @param mysource
	 *            the new mysource
	 */
	public void setMysource(final ChartDataSource mysource) { this.mysource = mysource; }

	/**
	 * Sets the name.
	 *
	 * @param name
	 *            the new name
	 */
	public void setName(final String name) { this.name = name; }

	/**
	 * Gets the serie legend.
	 *
	 * @param scope
	 *            the scope
	 * @return the serie legend
	 */
	public Comparable getSerieLegend(final IScope scope) {
		if (seriesLegend != null) return seriesLegend;
		return name;
	}

	/**
	 * Gets the series legend string.
	 *
	 * @return the series legend
	 */
	public String getSeriesLegend() { return seriesLegend; }

	/**
	 * Sets the series legend string.
	 *
	 * @param legend
	 *            the legend
	 */
	public void setSeriesLegend(final String legend) { this.seriesLegend = legend; }

	/**
	 * Gets the serie id.
	 *
	 * @param scope
	 *            the scope
	 * @return the serie id
	 */
	public String getSerieId(final IScope scope) {

		return name;
	}

	/**
	 * Gets the style.
	 *
	 * @param scope
	 *            the scope
	 * @return the style
	 */
	public String getStyle(final IScope scope) {
		return this.getMysource().getStyle(scope);
	}

	/**
	 * Gets the mycolor.
	 *
	 * @return the mycolor
	 */
	public IColor getMycolor() { return mycolor; }

	/**
	 * Gets the my medcolor.
	 *
	 * @return the my medcolor
	 */
	public IColor getMyMedcolor() { return mymedcolor; }

	/**
	 * Gets the my mincolor.
	 *
	 * @return the my mincolor
	 */
	public IColor getMyMincolor() { return mymincolor; }

	/**
	 * Sets the mycolor.
	 *
	 * @param mycolor
	 *            the new mycolor
	 */
	public void setMycolor(final IColor mycolor) { this.mycolor = mycolor; }

	/**
	 * Sets the my medcolor.
	 *
	 * @param mycolor
	 *            the new my medcolor
	 */
	public void setMyMedcolor(final IColor mycolor) { this.mymedcolor = mycolor; }

	/**
	 * Sets the my mincolor.
	 *
	 * @param mycolor
	 *            the new my mincolor
	 */
	public void setMyMincolor(final IColor mycolor) { this.mymincolor = mycolor; }

	/**
	 * Checks if is use Y err values.
	 *
	 * @return true, if is use Y err values
	 */
	public boolean isUseYErrValues() { return this.getMysource().useYErrValues; }

	/**
	 * Sets the use Y err values.
	 *
	 * @param useYErrValues
	 *            the new use Y err values
	 */
	public void setUseYErrValues(final boolean useYErrValues) { this.getMysource().useYErrValues = useYErrValues; }

	/**
	 * Checks if is use X err values.
	 *
	 * @return true, if is use X err values
	 */
	public boolean isUseXErrValues() { return this.getMysource().useXErrValues; }

	/**
	 * Sets the use X err values.
	 *
	 * @param useXErrValues
	 *            the new use X err values
	 */
	public void setUseXErrValues(final boolean useXErrValues) { this.getMysource().useXErrValues = useXErrValues; }

	/**
	 * Checks if is use Y min max values.
	 *
	 * @return true, if is use Y min max values
	 */
	public boolean isUseYMinMaxValues() { return this.getMysource().useYMinMaxValues; }

	/**
	 * Sets the use Y min max values.
	 *
	 * @param useYMinMaxValues
	 *            the new use Y min max values
	 */
	public void setUseYMinMaxValues(final boolean useYMinMaxValues) {
		this.getMysource().useYMinMaxValues = useYMinMaxValues;
	}

	/**
	 * Gets the c values.
	 *
	 * @param scope
	 *            the scope
	 * @return the c values
	 */
	public ArrayList<String> getCValues(final IScope scope) {

		if (isOngoing_update()) return oldcvalues;
		return cvalues;
	}

	/**
	 * Gets the x values.
	 *
	 * @param scope
	 *            the scope
	 * @return the x values
	 */
	public DoubleList getXValues(final IScope scope) {

		if (isOngoing_update()) return oldxvalues;
		return xvalues;
	}

	/**
	 * Gets the y values.
	 *
	 * @param scope
	 *            the scope
	 * @return the y values
	 */
	public DoubleList getYValues(final IScope scope) {

		if (isOngoing_update()) return oldyvalues;
		return yvalues;
	}

	/**
	 * Gets the s values.
	 *
	 * @param scope
	 *            the scope
	 * @return the s values
	 */
	public DoubleList getSValues(final IScope scope) {

		if (isOngoing_update()) return oldsvalues;
		return svalues;
	}

	/**
	 * Clear values.
	 *
	 * @param scope
	 *            the scope
	 */
	/*
	 * public void addxysvalue(double dx, double dy, double dz, int date) { xvalues.add(dx); yvalues.add(dy);
	 * svalues.add(dz); this.getDataset().serieToUpdateBefore.put(this.getName(), date);
	 *
	 * }
	 */
	public void clearValues(final IScope scope) {
		clearGeneration++;
		if (!cvalues.isEmpty()) { oldcvalues.clear(); oldcvalues.addAll(cvalues); cvalues.clear(); }
		if (!xvalues.isEmpty()) { oldxvalues.clear(); oldxvalues.addAll(xvalues); xvalues.clear(); }
		if (!yvalues.isEmpty()) { oldyvalues.clear(); oldyvalues.addAll(yvalues); yvalues.clear(); }
		if (!svalues.isEmpty()) { oldsvalues.clear(); oldsvalues.addAll(svalues); svalues.clear(); }

		if (!xerrvaluesmax.isEmpty()) xerrvaluesmax.clear();
		if (!yerrvaluesmax.isEmpty()) yerrvaluesmax.clear();
		if (!xerrvaluesmin.isEmpty()) xerrvaluesmin.clear();
		if (!yerrvaluesmin.isEmpty()) yerrvaluesmin.clear();
	}

	/**
	 * Gets the listvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param barvalues
	 *            the barvalues
	 * @param valuetype
	 *            the valuetype
	 * @param listvalue
	 *            the listvalue
	 * @return the listvalue
	 */
	private Object getlistvalue(final IScope scope, final Map barvalues, final String valuetype,
			final int listvalue) {

		if (barvalues == null || !barvalues.containsKey(valuetype)) return null;
		boolean uselist = true;
		if (listvalue < 0) { uselist = false; }
		final Object oexp = barvalues.get(valuetype);
		Object o = oexp;
		if (oexp instanceof IExpression<?>) { o = ((IExpression<?>) oexp).value(scope); }

		if (!uselist) return o;

		if (o instanceof IList) {
			final IList ol = GamaListFactory.castToList(scope, o);
			if (ol.isEmpty()) return null;
			if (IKeyword.COLOR.equals(valuetype)) return ol.get(listvalue % ol.size());
			return listvalue < ol.size() ? ol.get(listvalue) : null;
		}
		return o;

	}

	/**
	 * Addxbwvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param dx
	 *            the dx
	 * @param dmean
	 *            the dmean
	 * @param dmed
	 *            the dmed
	 * @param d25
	 *            the d25
	 * @param d75
	 *            the d75
	 * @param dmin
	 *            the dmin
	 * @param dmax
	 *            the dmax
	 * @param date
	 *            the date
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
		private void processColorValues(final IScope scope, final Map barvalues, final int listvalue) {
		if (barvalues == null || !barvalues.containsKey(IKeyword.COLOR)) return;
		final Object o = getlistvalue(scope, barvalues, IKeyword.COLOR, listvalue);
		if (o == null) return;
		if (o instanceof IList ol) {
			if (ol.size() == 1) { this.setMycolor(GamaColorFactory.castToColor(scope, ol.get(0))); }
			if (ol.size() == 2) {
				this.setMycolor(GamaColorFactory.castToColor(scope, ol.get(1)));
				this.setMyMincolor(GamaColorFactory.castToColor(scope, ol.get(0)));
			}
			if (ol.size() > 2) {
				this.setMyMincolor(GamaColorFactory.castToColor(scope, ol.get(0)));
				this.setMyMedcolor(GamaColorFactory.castToColor(scope, ol.get(1)));
				this.setMycolor(GamaColorFactory.castToColor(scope, ol.get(2)));
			}
		} else {
			this.setMycolor(GamaColorFactory.castToColor(scope, o));
		}
	}

	private void processMarkerSizeValues(final IScope scope, final Map barvalues, final int listvalue) {
		if (barvalues == null || !barvalues.containsKey(ChartDataStatement.MARKERSIZE)) return;
		final Object o = getlistvalue(scope, barvalues, ChartDataStatement.MARKERSIZE, listvalue);
		if (o == null) return;
		if (svalues.size() > xvalues.size()) { svalues.removeLast(); }
		svalues.add(ChartDataSource.asDouble(scope, o));
	}

	private void processYErrorValues(final IScope scope, final Map barvalues, final double dy, final int listvalue) {
		if (!this.isUseYErrValues() || barvalues == null) return;
		final Object o = getlistvalue(scope, barvalues, ChartDataStatement.YERR_VALUES, listvalue);
		if (o == null) return;
		if (o instanceof IList ol) {
			if (ol.size() > 1) {
				this.yerrvaluesmin.add(ChartDataSource.asDouble(scope, ol.get(0)));
				this.yerrvaluesmax.add(ChartDataSource.asDouble(scope, ol.get(1)));
			} else {
				this.yerrvaluesmin.add(dy - ChartDataSource.asDouble(scope, ol.get(0)));
				this.yerrvaluesmax.add(dy + ChartDataSource.asDouble(scope, ol.get(0)));
			}
		} else {
			this.yerrvaluesmin.add(dy - ChartDataSource.asDouble(scope, o));
			this.yerrvaluesmax.add(dy + ChartDataSource.asDouble(scope, o));
		}
	}

	private void processXErrorValues(final IScope scope, final Map barvalues, final double dx, final int listvalue) {
		if (!this.isUseXErrValues() || barvalues == null) return;
		final Object o = getlistvalue(scope, barvalues, ChartDataStatement.XERR_VALUES, listvalue);
		if (o == null) return;
		if (o instanceof IList ol) {
			if (ol.size() > 1) {
				this.xerrvaluesmin.add(ChartDataSource.asDouble(scope, ol.get(0)));
				this.xerrvaluesmax.add(ChartDataSource.asDouble(scope, ol.get(1)));
			} else {
				this.xerrvaluesmin.add(dx - ChartDataSource.asDouble(scope, ol.get(0)));
				this.xerrvaluesmax.add(dx + ChartDataSource.asDouble(scope, ol.get(0)));
			}
		} else {
			this.xerrvaluesmin.add(dx - ChartDataSource.asDouble(scope, o));
			this.xerrvaluesmax.add(dx + ChartDataSource.asDouble(scope, o));
		}
	}

public void addcbwvalue(final IScope scope, final String dx, final double dmean, final double dmed,
			final double d25, final double d75, final double dmin, final double dmax, final int date,
			final Map barvalues, final int listvalue) {

		cvalues.add(dx);
		yvalues.add(dmean);
		svalues.add(dmed);
		xerrvaluesmin.add(d25);
		xerrvaluesmax.add(d75);
		yerrvaluesmin.add(dmin);
		yerrvaluesmax.add(dmax);
		if (barvalues != null && barvalues.containsKey(IKeyword.COLOR)) {
			final Object o = getlistvalue(scope, barvalues, IKeyword.COLOR, listvalue);
			if (o != null) {
				if (o instanceof IColor col) {
					this.setMycolor(col);
				} else if (o instanceof IList) {
					final IList ol = GamaListFactory.castToList(scope, o);
					if (ol.size() == 1) {
						final Object c0 = ol.get(0);
						this.setMycolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
					}
					if (ol.size() == 2) {
						final Object c0 = ol.get(0);
						final Object c1 = ol.get(1);
						this.setMycolor(c1 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c1));
						this.setMyMincolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
					}
					if (ol.size() > 2) {
						final Object c0 = ol.get(0);
						final Object c1 = ol.get(1);
						final Object c2 = ol.get(2);
						this.setMyMincolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
						this.setMyMedcolor(c1 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c1));
						this.setMycolor(c2 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c2));
					}
				} else {
					final IColor col = GamaColorFactory.castToColor(scope, o);
					this.setMycolor(col);

				}
			}

		}
		this.getDataset().serieToUpdateBefore.put(this.getName(), date);

	}

	/**
	 * Addxysvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param dx
	 *            the dx
	 * @param dy
	 *            the dy
	 * @param ds
	 *            the ds
	 * @param date
	 *            the date
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
	public void addxysvalue(final IScope scope, final double dx, final double dy, final double ds, final int date,
			final Map barvalues, final int listvalue) {

		svalues.add(ds);
		addxyvalue(scope, dx, dy, date, barvalues, listvalue);

	}

	/**
	 * Inits the color.
	 *
	 * @param scope
	 *            the scope
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
	public void initColor(final IScope scope, final Map barvalues, final int listvalue) {
		if (barvalues != null && barvalues.containsKey(IKeyword.COLOR)) {

			final Object o = getlistvalue(scope, barvalues, IKeyword.COLOR, listvalue);
			if (o != null) {
				if (o instanceof IColor col) {
					this.setMycolor(col);
				} else if (o instanceof IList) {
					final IList ol = GamaListFactory.castToList(scope, o);
					if (ol.size() == 1) {
						final Object c0 = ol.get(0);
						this.setMycolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
					}
					if (ol.size() == 2) {
						final Object c0 = ol.get(0);
						final Object c1 = ol.get(1);
						this.setMycolor(c1 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c1));
						this.setMyMincolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
					}
					if (ol.size() > 2) {
						final Object c0 = ol.get(0);
						final Object c1 = ol.get(1);
						final Object c2 = ol.get(2);
						this.setMyMincolor(c0 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c0));
						this.setMyMedcolor(c1 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c1));
						this.setMycolor(c2 instanceof IColor col ? col : GamaColorFactory.castToColor(scope, c2));
					}
				} else {
					final IColor col = GamaColorFactory.castToColor(scope, o);
					this.setMycolor(col);

				}

			}

		}
		if (this.mycolor == null) {
			int idx = this.seriesIndex >= 0 ? this.seriesIndex : (mydataset != null ? mydataset.getDataSeriesIds(scope).size() - 1 : 0);
			this.setMycolor(ChartProperties.getDefaultSeriesColor(scope, Math.max(0, idx)));
		}
	}

	/**
	 * Addxyvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param dx
	 *            the dx
	 * @param dy
	 *            the dy
	 * @param date
	 *            the date
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
		public void addxyvalue(final IScope scope, final double dx, final double dy, final int date,
			final Map barvalues, final int listvalue) {
		xvalues.add(dx);
		yvalues.add(dy);
		initColor(scope, barvalues, listvalue);
		processMarkerSizeValues(scope, barvalues, listvalue);
		processYErrorValues(scope, barvalues, dy, listvalue);
		processXErrorValues(scope, barvalues, dx, listvalue);
		this.getDataset().serieToUpdateBefore.put(this.getName(), date);
	}

	/**
	 * Bulk-appends a list of Y values paired with {@code xSrc[0..n-1]} without per-point {@link Double} boxing on
	 * primitive {@code GamaFloatList}/{@code GamaIntList} inputs and hoisting per-series metadata updates out of the
	 * point loop.
	 */
	public void addxyvalues(final IScope scope, final DoubleList xSrc, final IList<?> yList, final int date,
			final Map barvalues, final int listvalue) {
		final int n = yList.size();
		if (n == 0) {
			initColor(scope, barvalues, listvalue);
			return;
		}
		xvalues.addRange(xSrc, 0, n);
		if (yList instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) {
			yvalues.addRange(fl.rawArray(), 0, n);
		} else if (yList instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) {
			yvalues.ensureCapacity(yvalues.size() + n);
			final int[] raw = il.rawArray();
			for (int i = 0; i < n; i++) { yvalues.add(raw[i]); }
		} else {
			yvalues.ensureCapacity(yvalues.size() + n);
			for (int i = 0; i < n; i++) { yvalues.add(ChartDataSource.asDouble(scope, yList.get(i))); }
		}
		initColor(scope, barvalues, listvalue);
		final boolean hasMarker = barvalues != null && barvalues.containsKey(ChartDataStatement.MARKERSIZE);
		final boolean hasYErr = this.isUseYErrValues() && barvalues != null;
		final boolean hasXErr = this.isUseXErrValues() && barvalues != null;
		if (hasMarker || hasYErr || hasXErr) {
			final int yStart = yvalues.size() - n;
			final int xStart = xvalues.size() - n;
			for (int i = 0; i < n; i++) {
				if (hasMarker) { processMarkerSizeValues(scope, barvalues, listvalue); }
				if (hasYErr) { processYErrorValues(scope, barvalues, yvalues.get(yStart + i), listvalue); }
				if (hasXErr) { processXErrorValues(scope, barvalues, xvalues.get(xStart + i), listvalue); }
			}
		}
		this.getDataset().serieToUpdateBefore.put(this.getName(), date);
	}

	/**
	 * Addcysvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param dx
	 *            the dx
	 * @param dy
	 *            the dy
	 * @param ds
	 *            the ds
	 * @param date
	 *            the date
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
	public void addcysvalue(final IScope scope, final String dx, final double dy, final double ds, final int date,
			final Map barvalues, final int listvalue) {

		svalues.add(ds);
		addcyvalue(scope, dx, dy, date, barvalues, listvalue);

	}

	/**
	 * Addcyvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param dx
	 *            the dx
	 * @param dy
	 *            the dy
	 * @param date
	 *            the date
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
		public void addcyvalue(final IScope scope, final String dx, final double dy, final int date,
			final Map barvalues, final int listvalue) {
		cvalues.add(dx);
		yvalues.add(dy);
		processColorValues(scope, barvalues, listvalue);
		processMarkerSizeValues(scope, barvalues, listvalue);
		processYErrorValues(scope, barvalues, dy, listvalue);
		this.getDataset().serieToUpdateBefore.put(this.getName(), date);
	}

	/**
	 * Endupdate.
	 *
	 * @param scope
	 *            the scope
	 */
	public void endupdate(final IScope scope) {
		this.ongoing_update = false;
	}

	/**
	 * Startupdate.
	 *
	 * @param scope
	 *            the scope
	 */
	public void startupdate(final IScope scope) {
		this.ongoing_update = true;
	}

	/**
	 * Savelistd.
	 *
	 * @param scope
	 *            the scope
	 * @param history
	 *            the history
	 * @param mylist
	 *            the mylist
	 */
	private void savelistd(final IScope scope, final ChartHistory history, final DoubleList mylist) {
		if (mylist.size() == 0) {
			history.append(",");
			return;
		}
		for (int i = 0; i < mylist.size(); i++) { history.append((float) mylist.get(i) + ","); }
	}

	/**
	 * Savelists.
	 *
	 * @param scope
	 *            the scope
	 * @param history
	 *            the history
	 * @param mylist
	 *            the mylist
	 */
	private void savelists(final IScope scope, final ChartHistory history, final ArrayList mylist) {
		if (mylist.size() == 0) return;
		for (Object element : mylist) { history.append(Cast.asString(scope, element) + ","); }

	}

	/**
	 * Savehistory.
	 *
	 * @param scope
	 *            the scope
	 * @param history
	 *            the history
	 */
	public void savehistory(final IScope scope, final ChartHistory history) {
		history.append(this.getSerieLegend(scope) + ",");
		if (mysource.isByCategory()) {
			if (this.cvalues.size() > 0) {
				if (this.getMysource().isCumulative()) {
					history.append(this.cvalues.get(this.cvalues.size() - 1) + ",");
				} else {
					savelists(scope, history, this.cvalues);
				}
			}
		} else if (this.xvalues.size() > 0) {
			if (this.getMysource().isCumulative()) {
				history.append(this.xvalues.get(this.xvalues.size() - 1) + ",");
			} else {
				savelistd(scope, history, this.xvalues);
			}

		}
		if (this.yvalues.size() > 0) {
			if (this.getMysource().isCumulative()) {
				history.append(this.yvalues.get(this.yvalues.size() - 1) + ",");
			} else {
				savelistd(scope, history, this.yvalues);
			}

		}
		if (this.svalues.size() > 0 && this.svalues.size() >= this.yvalues.size()) {
			if (this.getMysource().isCumulative()) {
				history.append(this.svalues.get(this.svalues.size() - 1) + ",");
			} else {
				savelistd(scope, history, this.svalues);
			}

		}
	}

	/**
	 * Gets the line thickness.
	 *
	 * @return the line thickness
	 */
	public IExpression<?> getLineThickness() { return getMysource().getLineThickness(); }

}
