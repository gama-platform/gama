/*******************************************************************************************************
 *
 * ChartDataSource.java, in gama.extension.charts, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.charts;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import gama.annotations.constants.IKeyword;
import gama.api.gaml.GAML;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.GamaPointFactory;
import gama.api.types.geometry.IPoint;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.matrix.GamaMatrixFactory;
import gama.api.types.matrix.IMatrix;
import gama.api.ui.displays.IChartDataSource;

/**
 * The Class ChartDataSource.
 */
@SuppressWarnings ({ "rawtypes" })
public class ChartDataSource implements IChartDataSource {

	private boolean hasExtraValues() {
		if (useYErrValues || useXErrValues) return true;
		if (useYMinMaxValues || useSize) return true;
		return useColorExp;
	}

	private static void addValue(final IScope scope, final Map<String, Object> map, final boolean flag, final String key, final IExpression<?> exp) {
		if (flag && exp != null) {
			map.put(key, exp.value(scope));
		}
	}

	protected Map<String, Object> computeBarValues(final IScope scope) {
		if (!hasExtraValues()) return null;
		final Map<String, Object> barvalues = new HashMap<>(4);
		addValue(scope, barvalues, useYErrValues, ChartDataStatement.YERR_VALUES, valueyerr);
		addValue(scope, barvalues, useXErrValues, ChartDataStatement.XERR_VALUES, valuexerr);
		addValue(scope, barvalues, useYMinMaxValues, ChartDataStatement.XERR_VALUES, valueyminmax);
		addValue(scope, barvalues, useSize, ChartDataStatement.MARKERSIZE, sizeexp);
		addValue(scope, barvalues, useColorExp, IKeyword.COLOR, colorexp);
		return barvalues;
	}


	public static double asDouble(final IScope scope, final Object o) {
		if (o instanceof Number n) return n.doubleValue();
		return Cast.asFloat(scope, o);
	}


	/** The value. */
	IExpression<?> value;

	/** The valueyerr. */
	IExpression<?> valueyerr;

	/** The valuexerr. */
	IExpression<?> valuexerr;

	/** The valueyminmax. */
	IExpression<?> valueyminmax;

	/** The colorexp. */
	IExpression<?> colorexp;

	/** The sizeexp. */
	IExpression<?> sizeexp;

	/** The markershapeexp. */
	IExpression<?> markershapeexp;

	/** The unique marker name. */
	String uniqueMarkerName;

	/** The style. */
	String style = IKeyword.DEFAULT;

	/** The my series. */
	// Object lastvalue;
	final LinkedHashMap<String, ChartDataSeries> mySeries = new LinkedHashMap<>();

	/** The my dataset. */
	ChartDataSet myDataset;

	/** The is cumulative. */
	private boolean isCumulative = false;

	/** The is cumulative Y. */
	boolean isCumulativeY = false;

	/** The force cumulative. */
	boolean forceCumulative = false;

	/** The force cumulative Y. */
	boolean forceCumulativeY = false;

	/** The use marker. */
	boolean useMarker = ChartPreferences.CHART_SHOW_MARKERS.getValue();

	/** The fill marker. */
	boolean fillMarker = true;

	/** The show line. */
	boolean showLine = true;

	/** The use second Y axis. */
	boolean useSecondYAxis = false;

	/** The use size. */
	boolean useSize = false;

	/** The use Y err values. */
	boolean useYErrValues = false;

	/** The use X err values. */
	boolean useXErrValues = false;

	/** The use Y min max values. */
	boolean useYMinMaxValues = false;

	/** The use color exp. */
	boolean useColorExp = false;

	/** The use marker shape exp. */
	boolean useMarkerShapeExp = false;

	/** Is Box and whisker. */
	boolean isBoxAndWhiskerData = false;

	/** Whether the statement declaring this source has been executed in the last evaluation of the chart body. */
	boolean active = true;

	/**
	 * Checks if is active.
	 *
	 * @return true, if is active
	 */
	public boolean isActive() { return active; }

	/**
	 * Sets the active.
	 *
	 * @param active
	 *            the new active
	 */
	public void setActive(final boolean active) { this.active = active; }

	/** The line thickness. */
	IExpression<?> lineThickness = GAML.getExpressionFactory().createConst(ChartPreferences.CHART_LINE_THICKNESS.getValue(), Types.FLOAT);

	/**
	 * Clone me.
	 *
	 * @param scope
	 *            the scope
	 * @param chartCycle
	 *            the chart cycle
	 * @param source
	 *            the source
	 * @return true, if successful
	 */
	public boolean cloneMe(final IScope scope, final int chartCycle, final ChartDataSource source) {
		value = source.value;
		valueyerr = source.valueyerr;
		valuexerr = source.valuexerr;
		valueyminmax = source.valueyminmax;
		colorexp = source.colorexp;
		sizeexp = source.sizeexp;
		markershapeexp = source.markershapeexp;
		uniqueMarkerName = source.uniqueMarkerName;
		style = source.style;
		myDataset = source.myDataset;
		isCumulative = source.isCumulative;
		isCumulativeY = source.isCumulativeY;
		forceCumulative = source.forceCumulative;
		forceCumulativeY = source.forceCumulativeY;
		useMarker = source.useMarker;
		fillMarker = source.fillMarker;
		showLine = source.showLine;
		useSize = source.useSize;
		useYErrValues = source.useYErrValues;
		useXErrValues = source.useXErrValues;
		useYMinMaxValues = source.useYMinMaxValues;
		useColorExp = source.useColorExp;
		useMarkerShapeExp = source.useMarkerShapeExp;
		lineThickness = source.lineThickness;
		isBoxAndWhiskerData = source.isBoxAndWhiskerData;
		active = source.active;
		return true;
	}

	/**
	 * Gets the clone.
	 *
	 * @param scope
	 *            the scope
	 * @param chartCycle
	 *            the chart cycle
	 * @return the clone
	 */
	public ChartDataSource getClone(final IScope scope, final int chartCycle) {
		final ChartDataSource res = new ChartDataSource();
		res.cloneMe(scope, chartCycle, this);
		return res;
	}

	/**
	 * Gets the valueyerr.
	 *
	 * @return the valueyerr
	 */
	public IExpression<?> getValueyerr() { return valueyerr; }

	/**
	 * Gets the valuexerr.
	 *
	 * @return the valuexerr
	 */
	public IExpression<?> getValuexerr() { return valuexerr; }

	/**
	 * Gets the valueyminmax.
	 *
	 * @return the valueyminmax
	 */
	public IExpression<?> getValueyminmax() { return valueyminmax; }

	/**
	 * Gets the unique marker name.
	 *
	 * @return the unique marker name
	 */
	public String getUniqueMarkerName() { return uniqueMarkerName; }

	/**
	 * Checks if is use size.
	 *
	 * @return true, if is use size
	 */
	public boolean isUseSize() { return useSize; }

	/**
	 * Sets the use size.
	 *
	 * @param useSize
	 *            the new use size
	 */
	public void setUseSize(final boolean useSize) { this.useSize = useSize; }

	/**
	 * Checks if is box and whisker data.
	 *
	 * @return true, if is box and whisker data
	 */
	public boolean isBoxAndWhiskerData() { return isBoxAndWhiskerData; }

	/**
	 * Sets the checks if is box and whisker data.
	 *
	 * @param isBoxAndWhiskerData
	 *            the new checks if is box and whisker data
	 */
	@Override
	public void setisBoxAndWhiskerData(final boolean isBoxAndWhiskerData) {
		this.isBoxAndWhiskerData = isBoxAndWhiskerData;
	}

	/**
	 * Sets the line thickness.
	 *
	 * @param thickness
	 *            the new line thickness
	 */
	public void setLineThickness(final IExpression<?> thickness) {
		if (thickness != null) { lineThickness = thickness; }
	}

	/**
	 * Gets the line thickness.
	 *
	 * @return the line thickness
	 */
	public IExpression<?> getLineThickness() { return lineThickness; }

	/**
	 * Gets the colorexp.
	 *
	 * @return the colorexp
	 */
	public IExpression<?> getColorexp() { return colorexp; }

	/**
	 * Checks if is use Y err values.
	 *
	 * @return true, if is use Y err values
	 */
	public boolean isUseYErrValues() { return useYErrValues; }

	/**
	 * Sets the use Y err values.
	 *
	 * @param useYErrValues
	 *            the new use Y err values
	 */
	public void setUseYErrValues(final boolean useYErrValues) { this.useYErrValues = useYErrValues; }

	/**
	 * Checks if is use X err values.
	 *
	 * @return true, if is use X err values
	 */
	public boolean isUseXErrValues() { return useXErrValues; }

	/**
	 * Sets the use X err values.
	 *
	 * @param useXErrValues
	 *            the new use X err values
	 */
	@Override
	public void setUseXErrValues(final boolean useXErrValues) { this.useXErrValues = useXErrValues; }

	/**
	 * Checks if is use Y min max values.
	 *
	 * @return true, if is use Y min max values
	 */
	public boolean isUseYMinMaxValues() { return useYMinMaxValues; }

	/**
	 * Sets the use Y min max values.
	 *
	 * @param useYMinMaxValues
	 *            the new use Y min max values
	 */
	public void setUseYMinMaxValues(final boolean useYMinMaxValues) { this.useYMinMaxValues = useYMinMaxValues; }

	/**
	 * Checks if is by category.
	 *
	 * @return true, if is by category
	 */
	public boolean isByCategory() { return this.getDataset().isByCategory(); }

	/**
	 * Checks if is common X series.
	 *
	 * @return true, if is common X series
	 */
	public boolean isCommonXSeries() { return this.getDataset().isCommonXSeries(); }

	/**
	 * Checks if is common Y series.
	 *
	 * @return true, if is common Y series
	 */
	public boolean isCommonYSeries() { return this.getDataset().isCommonYSeries(); }

	/**
	 * Checks if is cumulative.
	 *
	 * @return true, if is cumulative
	 */
	public boolean isCumulative() { return isCumulative; }

	/**
	 * Sets the cumulative.
	 *
	 * @param scope
	 *            the scope
	 * @param isCumulative
	 *            the is cumulative
	 */
	@Override
	public void setCumulative(final IScope scope, final boolean isCumulative) {
		if (!forceCumulative) { this.isCumulative = isCumulative; }
	}

	/**
	 * Checks if is cumulative Y.
	 *
	 * @return true, if is cumulative Y
	 */
	public boolean isCumulativeY() { return isCumulativeY; }

	/**
	 * Sets the cumulative Y.
	 *
	 * @param scope
	 *            the scope
	 * @param isCumulative
	 *            the is cumulative
	 */
	@Override
	public void setCumulativeY(final IScope scope, final boolean isCumulative) {
		if (!forceCumulativeY) { this.isCumulativeY = isCumulative; }
		if (this.isCumulativeY) { this.getDataset().setForceNoYAccumulate(false); }
	}

	/**
	 * Sets the force cumulative.
	 *
	 * @param scope
	 *            the scope
	 * @param b
	 *            the b
	 */
	public void setForceCumulative(final IScope scope, final boolean b) {
		this.forceCumulative = b;

	}

	/**
	 * Gets the dataset.
	 *
	 * @return the dataset
	 */
	public ChartDataSet getDataset() { return myDataset; }

	/**
	 * Sets the dataset.
	 *
	 * @param scope
	 *            the scope
	 * @param myDataset
	 *            the my dataset
	 */
	public void setDataset(final IScope scope, final ChartDataSet myDataset) {
		this.myDataset = myDataset;
		if (myDataset.getStyle(scope) != null) { this.setStyle(scope, myDataset.getStyle(scope)); }
	}

	/**
	 * Sets the style.
	 *
	 * @param scope
	 *            the scope
	 * @param stval
	 *            the stval
	 */
	public void setStyle(final IScope scope, final String stval) {
		style = stval;
	}

	/**
	 * Gets the style.
	 *
	 * @param scope
	 *            the scope
	 * @return the style
	 */
	public String getStyle(final IScope scope) {
		if (IKeyword.DEFAULT.equals(style) || style == null) {
			String dsStyle = this.getDataset() != null ? this.getDataset().getStyle(scope) : null;
			if (dsStyle == null || IKeyword.DEFAULT.equals(dsStyle)) {
				if (isByCategory()) return IKeyword.BAR;
				return ChartPreferences.CHART_SERIES_STYLE.getValue();
			}
			return dsStyle;
		}
		return style;
	}

	/** Whether {@link #value} has already been offered to the bytecode accelerator for precompilation. */
	private boolean valuePrecompiled;

	/**
	 * Sets the value exp.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setValueExp(final IScope scope, final IExpression<?> expval) {
		value = expval;
		valuePrecompiled = false;
	}

	/** Evaluates {@link #value}, precompiling it into bytecode on first use so list expressions avoid interpretation. */
	protected Object evaluateValue(final IScope scope) {
		if (value == null) return null;
		if (!valuePrecompiled) {
			valuePrecompiled = true;
			final var cur = scope.getCurrentObjectOrAgent();
			value.precompile(cur != null ? cur.getSpecies() : null, scope.getModel());
		}
		return value.value(scope);
	}

	/**
	 * Gets the value.
	 *
	 * @return the value
	 */
	public IExpression<?> getValue() { return value; }

	/**
	 * Gets the data type.
	 *
	 * @param scope
	 *            the scope
	 * @param o
	 *            the o
	 * @return the data type
	 */
	public int get_data_type(final IScope scope, final Object o) {
		// final int type = this.DATA_TYPE_NULL;
		if (o == null) return IChartDataSource.DATA_TYPE_NULL;
		if (o instanceof IPoint) return IChartDataSource.DATA_TYPE_POINT;
		if (o instanceof IMatrix) {
			final IMatrix l1value = GamaMatrixFactory.castToMatrix(scope, o);
			if (l1value.length(scope) == 0) return IChartDataSource.DATA_TYPE_MATRIX_DOUBLE;
			final Object o2 = l1value.get(scope, 0, 0);
			if (o2 instanceof IPoint) return IChartDataSource.DATA_TYPE_MATRIX_POINT;
			if (o2 instanceof IList) return IChartDataSource.DATA_TYPE_MATRIX_LIST_DOUBLE;
			return IChartDataSource.DATA_TYPE_MATRIX_DOUBLE;
		}
		if (o instanceof gama.api.types.list.GamaFloatList fl && fl.isPrimitive()) {
			final int n = fl.size();
			if (n == 0 || n > 3) return IChartDataSource.DATA_TYPE_LIST_DOUBLE_N;
			return n == 3 ? IChartDataSource.DATA_TYPE_LIST_DOUBLE_3 : IChartDataSource.DATA_TYPE_LIST_DOUBLE_12;
		}
		if (o instanceof gama.api.types.list.GamaIntList il && il.isPrimitive()) {
			final int n = il.size();
			if (n == 0 || n > 3) return IChartDataSource.DATA_TYPE_LIST_DOUBLE_N;
			return n == 3 ? IChartDataSource.DATA_TYPE_LIST_DOUBLE_3 : IChartDataSource.DATA_TYPE_LIST_DOUBLE_12;
		}
		if (o instanceof IList) {

			final IList l1value = GamaListFactory.castToList(scope, o);
			if (l1value.length(scope) == 0) return IChartDataSource.DATA_TYPE_LIST_DOUBLE_N;
			final Object o2 = l1value.get(0);
			if (o2 instanceof IPoint) return IChartDataSource.DATA_TYPE_LIST_POINT;
			if (o2 instanceof IList) {
				final IList l2value = GamaListFactory.castToList(scope, o2);
				if (l2value.length(scope) == 0) return IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N;
				final Object o3 = l2value.get(0);
				if (o3 instanceof IList) return IChartDataSource.DATA_TYPE_LIST_LIST_LIST_DOUBLE;
				if (o3 instanceof IPoint) return IChartDataSource.DATA_TYPE_LIST_LIST_POINT;
				if (l2value.length(scope) == 1 || l2value.length(scope) == 2)
					return IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12;
				if (l2value.length(scope) == 3) return IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3;
				if (l2value.length(scope) > 3) return IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N;
			}

			if (l1value.length(scope) == 1 || l1value.length(scope) == 2)
				return IChartDataSource.DATA_TYPE_LIST_DOUBLE_12;
			if (l1value.length(scope) == 3) return IChartDataSource.DATA_TYPE_LIST_DOUBLE_3;
			if (l1value.length(scope) > 3) return IChartDataSource.DATA_TYPE_LIST_DOUBLE_N;
		}
		return IChartDataSource.DATA_TYPE_DOUBLE;
	}

	// void updateseriewithvalue(final IScope scope, final ChartDataSeries myserie, final IExpression expr,
	// final int chartCycle, final Map<String, Object> barvalues, final int listvalue) {
	// final int type_val = this.computeTypeOfData(scope, expr);
	/**
	 * Updateseriewithvalue.
	 *
	 * @param scope
	 *            the scope
	 * @param myserie
	 *            the myserie
	 * @param newValue
	 *            the o
	 * @param chartCycle
	 *            the chart cycle
	 * @param barvalues
	 *            the barvalues
	 * @param listvalue
	 *            the listvalue
	 */
	// final Object o = expr.value(scope);
	void updateseriewithvalue(final IScope scope, final ChartDataSeries myserie, final Object newValue,
			final int chartCycle, final Map<String, Object> barvalues, final int listvalue) {
		final int type_val = this.get_data_type(scope, newValue);
		// could move into outputs object... would be (a little) less complex.
		// But less factorisation...

		if (!this.isCumulative() && !this.isCumulativeY()) {
			myserie.clearValues(scope);
			myserie.startupdate(scope);

		}
		if (!this.isCommonYSeries()) {

			// series charts (series/bw/...)
			if (this.isCommonXSeries() && !this.isByCategory()) {
				if (this.isCumulative()) {
					// new cumulative Y value

					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addxysvalue(scope,
									getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()), pvalue.getX(),
									pvalue.getY(), chartCycle, barvalues, listvalue);
							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList lvalue = GamaListFactory.castToList(scope, newValue);
							if (lvalue.length(scope) == 0) {
								myserie.initColor(scope, barvalues, listvalue);
							} else if (lvalue.length(scope) == 1) {
								myserie.addxyvalue(scope,
										getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()),
										asDouble(scope, lvalue.get(0)), chartCycle, barvalues, listvalue);
							} else {
								myserie.addxysvalue(scope,
										getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()),
										asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
										chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addxyvalue(scope,
									getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()), dvalue,
									chartCycle, barvalues, listvalue);

							break;
						}

					}

				} else {
					// new non cumulative y value
					// serie in the order of the dataset
					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(0), pvalue.getX(),
									pvalue.getY(), chartCycle, barvalues, listvalue);

							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList l1value =
									newValue instanceof IList l ? l : GamaListFactory.castToList(scope, newValue);
							if (l1value.isEmpty()) {
								myserie.initColor(scope, barvalues, listvalue);
							} else {
								final int n = l1value.size();
								final DoubleList xSeries = getDataset().getXSeriesValues();
								while (xSeries.size() < n) { getDataset().updateXValues(scope, chartCycle, n); }
								myserie.addxyvalues(scope, xSeries, l1value, chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_LIST_LIST_POINT:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N: {
							final IList l1value = GamaListFactory.castToList(scope, newValue);
							if (l1value.isEmpty()) {
								myserie.initColor(scope, barvalues, listvalue);
							} else {
								for (int n1 = 0; n1 < l1value.size(); n1++) {
									final Object o2 = l1value.get(n1);
									final IList lvalue = GamaListFactory.castToList(scope, o2);
									if (lvalue.length(scope) == 1) {
										myserie.addxyvalue(scope, getDataset().getXSeriesValues().get(n1),
												asDouble(scope, lvalue.get(0)), chartCycle, barvalues, listvalue);

									}
									if (lvalue.length(scope) > 1) {
										myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(n1),
												asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
												chartCycle, barvalues, listvalue);
									}

								}
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addxyvalue(
									scope, /* getDataset().getXSeriesValues().get(0) */ getDataset().getXSeriesValues()
											.get(getDataset().getCommonXIndex()),
									dvalue, chartCycle, barvalues, listvalue);
							break;

						}

					}

				}

			}

			// xy charts
			if (!this.isByCategory() && !this.isCommonXSeries()) {

				if (this.isCumulative()) {
					// new cumulative XY value

					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addxysvalue(scope, pvalue.getX(), pvalue.getY(), pvalue.getZ(), chartCycle,
									barvalues, listvalue);

							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList lvalue = GamaListFactory.castToList(scope, newValue);
							if (lvalue.length(scope) < 2) {

							}
							if (lvalue.length(scope) == 2) {
								myserie.addxyvalue(scope, asDouble(scope, lvalue.get(0)),
										asDouble(scope, lvalue.get(1)), chartCycle, barvalues, listvalue);
							}
							if (lvalue.length(scope) > 2) {
								myserie.addxysvalue(scope, asDouble(scope, lvalue.get(0)),
										asDouble(scope, lvalue.get(1)), asDouble(scope, lvalue.get(2)),
										chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addxyvalue(scope,
									getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()), dvalue,
									chartCycle, barvalues, listvalue);

							break;
						}

					}

				} else {
					// new XY values
					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addxysvalue(scope, pvalue.getX(), pvalue.getY(), pvalue.getZ(), chartCycle,
									barvalues, listvalue);

							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList lvalue = GamaListFactory.castToList(scope, newValue);
							if (lvalue.length(scope) < 2) {

							}
							if (lvalue.length(scope) == 2) {
								myserie.addxyvalue(scope, asDouble(scope, lvalue.get(0)),
										asDouble(scope, lvalue.get(1)), chartCycle, barvalues, listvalue);
							}
							if (lvalue.length(scope) > 2) {
								myserie.addxysvalue(scope, asDouble(scope, lvalue.get(0)),
										asDouble(scope, lvalue.get(1)), asDouble(scope, lvalue.get(2)),
										chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_LIST_POINT:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N: {
							final IList l1value = GamaListFactory.castToList(scope, newValue);
							for (final Object o2 : l1value) {
								final IList lvalue = GamaListFactory.castToList(scope, o2);
								if (lvalue.length(scope) < 2) {

								}
								if (lvalue.length(scope) == 2) {
									myserie.addxyvalue(scope, asDouble(scope, lvalue.get(0)),
											asDouble(scope, lvalue.get(1)), chartCycle, barvalues, listvalue);
								}
								if (lvalue.length(scope) > 2) {
									myserie.addxysvalue(scope, asDouble(scope, lvalue.get(0)),
											asDouble(scope, lvalue.get(1)), asDouble(scope, lvalue.get(2)),
											chartCycle, barvalues, listvalue);
								}

							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addxyvalue(scope,
									getDataset().getXSeriesValues().get(getDataset().getCommonXIndex()), dvalue,
									chartCycle, barvalues, listvalue);
							break;

						}

					}

				}

			}

			// category charts
			if (this.isByCategory()) {

				if (this.isCumulative()) {
					// new cumulative category value
					// category is the last of the dataset

					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addcysvalue(scope, getDataset().getLastCategories(scope), pvalue.getX(),
									pvalue.getY(), chartCycle, barvalues, listvalue);
							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList lvalue = GamaListFactory.castToList(scope, newValue);
							if (lvalue.length(scope) == 0) {

							}
							if (lvalue.length(scope) == 1) {
								myserie.addcyvalue(scope, getDataset().getLastCategories(scope),
										asDouble(scope, lvalue.get(0)), chartCycle, barvalues, listvalue);
							}
							if (lvalue.length(scope) > 1 && (lvalue.length(scope) < 6 || !this.isBoxAndWhiskerData())) {
								myserie.addcysvalue(scope, getDataset().getLastCategories(scope),
										asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
										chartCycle, barvalues, listvalue);
							}
							if (lvalue.length(scope) > 5 && this.isBoxAndWhiskerData()) {
								myserie.addcbwvalue(scope, getDataset().getLastCategories(scope),
										asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
										asDouble(scope, lvalue.get(2)), asDouble(scope, lvalue.get(3)),
										asDouble(scope, lvalue.get(4)), asDouble(scope, lvalue.get(5)),
										chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addcyvalue(scope, getDataset().getLastCategories(scope), dvalue, chartCycle,
									barvalues, listvalue);

							break;
						}

					}

				} else {
					// new non cumulative category value
					// category in the order of the dataset
					switch (type_val) {
						case IChartDataSource.DATA_TYPE_POINT: {
							final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
							myserie.addcysvalue(scope, getDataset().getCategories(scope, 0), pvalue.getX(),
									pvalue.getY(), chartCycle, barvalues, listvalue);

							break;
						}
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
							final IList l1value = GamaListFactory.castToList(scope, newValue);
							for (int n1 = 0; n1 < l1value.size(); n1++) {
								final Object o2 = l1value.get(n1);
								myserie.addcyvalue(scope, getDataset().getCategories(scope, n1),
										asDouble(scope, o2), chartCycle, barvalues, listvalue);
							}
							break;

						}
						case IChartDataSource.DATA_TYPE_LIST_LIST_POINT:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3:
						case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N: {
							final IList l1value = GamaListFactory.castToList(scope, newValue);
							for (int n1 = 0; n1 < l1value.size(); n1++) {
								final Object o2 = l1value.get(n1);
								final IList lvalue = GamaListFactory.castToList(scope, o2);
								if (lvalue.length(scope) == 1) {
									myserie.addcyvalue(scope, getDataset().getCategories(scope, n1),
											asDouble(scope, lvalue.get(0)), chartCycle, barvalues, listvalue);

								}
								if (lvalue.length(scope) > 1
										&& (lvalue.length(scope) < 6 || !this.isBoxAndWhiskerData())) {
									myserie.addcysvalue(scope, getDataset().getCategories(scope, n1),
											asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
											chartCycle, barvalues, listvalue);
								}
								if (lvalue.length(scope) > 5 && this.isBoxAndWhiskerData()) {
									myserie.addcbwvalue(scope, getDataset().getCategories(scope, n1),
											asDouble(scope, lvalue.get(0)), asDouble(scope, lvalue.get(1)),
											asDouble(scope, lvalue.get(2)), asDouble(scope, lvalue.get(3)),
											asDouble(scope, lvalue.get(4)), asDouble(scope, lvalue.get(5)),
											chartCycle, barvalues, listvalue);
								}

							}
							break;

						}
						case IChartDataSource.DATA_TYPE_NULL: {
							// last value?
							break;
						}
						case IChartDataSource.DATA_TYPE_DOUBLE:
						default: {
							final Double dvalue = asDouble(scope, newValue);
							myserie.addcyvalue(scope, getDataset().getCategories(scope, 0), dvalue, chartCycle,
									barvalues, listvalue);
							break;

						}

					}

				}

			}

		}
		if (this.isCommonYSeries() && !this.isCumulative()) {
			// new non cumulative z value
			// serie in the order of the dataset

			switch (type_val) {
				case IChartDataSource.DATA_TYPE_POINT: {
					final IPoint pvalue = GamaPointFactory.castToPoint(scope, newValue);
					myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(0),
							getDataset().getYSeriesValues().get(0), pvalue.getX(), chartCycle, barvalues, listvalue);

					break;
				}
				case IChartDataSource.DATA_TYPE_LIST_DOUBLE_12:
				case IChartDataSource.DATA_TYPE_LIST_DOUBLE_3:
				case IChartDataSource.DATA_TYPE_LIST_DOUBLE_N: {
					final IList l1value = GamaListFactory.castToList(scope, newValue);
					for (int n1 = 0; n1 < l1value.size(); n1++) {
						final Object o2 = l1value.get(n1);
						while (n1 >= getDataset().getXSeriesValues().size()) {
							getDataset().updateXValues(scope, chartCycle, l1value.size());
						}
						myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(n1),
								getDataset().getCurrentCommonYValue(), asDouble(scope, o2), chartCycle, barvalues,
								listvalue);
					}
					break;

				}
				case IChartDataSource.DATA_TYPE_LIST_LIST_POINT:
				case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_12:
				case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_3:
				case IChartDataSource.DATA_TYPE_LIST_LIST_DOUBLE_N: {
					final IList l1value = GamaListFactory.castToList(scope, newValue);
					for (int n1 = 0; n1 < l1value.size(); n1++) {
						final Object o2 = l1value.get(n1);
						final IList lvalue = GamaListFactory.castToList(scope, o2);
						while (n1 >= getDataset().getXSeriesValues().size()) {
							getDataset().updateXValues(scope, chartCycle, l1value.size());
						}
						for (int n2 = 0; n2 < lvalue.size(); n2++) {
							while (n2 >= getDataset().getYSeriesValues().size()) {
								getDataset().updateYValues(scope, chartCycle, lvalue.size());
							}
							myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(n1),
									getDataset().getYSeriesValues().get(n2), asDouble(scope, lvalue.get(n2)),
									chartCycle, barvalues, listvalue);

						}

					}
					break;

				}
				case IChartDataSource.DATA_TYPE_MATRIX_DOUBLE: {
					// Unpack 2D numeric matrices directly into heatmap (x=col, y=row, s=value) cells.
					final IMatrix mvalue = GamaMatrixFactory.castToMatrix(scope, newValue);
					final int cols = mvalue.getCols(scope);
					final int rows = mvalue.getRows(scope);
					for (int c = 0; c < cols; c++) {
						while (c >= getDataset().getXSeriesValues().size()) {
							getDataset().updateXValues(scope, chartCycle, cols);
						}
						for (int r = 0; r < rows; r++) {
							while (r >= getDataset().getYSeriesValues().size()) {
								getDataset().updateYValues(scope, chartCycle, rows);
							}
							myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(c),
									getDataset().getYSeriesValues().get(r), asDouble(scope, mvalue.get(scope, c, r)),
									chartCycle, barvalues, listvalue);
						}
					}
					break;
				}
				case IChartDataSource.DATA_TYPE_NULL: {
					// last value?
					break;
				}
				case IChartDataSource.DATA_TYPE_DOUBLE:
				default: {
					final Double dvalue = asDouble(scope, newValue);
					myserie.addxysvalue(scope, getDataset().getXSeriesValues().get(0),
							getDataset().getYSeriesValues().get(0), dvalue, chartCycle, barvalues, listvalue);
					break;

				}

			}

		}
		if (!this.isCumulative()) {
			myserie.endupdate(scope);

		}

	}

	/**
	 * Gets the series.
	 *
	 * @return the series
	 */
	public LinkedHashMap<String, ChartDataSeries> getSeries() { return mySeries; }

	/**
	 * Sets the value.
	 *
	 * @param value
	 *            the new value
	 */
	public void setValue(final IExpression<?> value) { this.value = value; }

	/**
	 * Sets the Y err value exp.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setYErrValueExp(final IScope scope, final IExpression<?> expval) {
		this.setUseYErrValues(true);
		this.valueyerr = expval;

	}

	/**
	 * Sets the X err value exp.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setXErrValueExp(final IScope scope, final IExpression<?> expval) {
		this.setUseXErrValues(true);
		this.valuexerr = expval;

	}

	/**
	 * Sets the Y min max value exp.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setYMinMaxValueExp(final IScope scope, final IExpression<?> expval) {
		this.setUseYMinMaxValues(true);
		this.valueyminmax = expval;

	}

	/**
	 * Sets the marker shape.
	 *
	 * @param scope
	 *            the scope
	 * @param stval
	 *            the stval
	 */
	public void setMarkerShape(final IScope scope, final String stval) {
		// markerName is useless, for now creates/modifies the output
		uniqueMarkerName = stval;
		if (ChartDataStatement.MARKER_EMPTY.equals(uniqueMarkerName)) { this.setMarkerBool(scope, false); }
	}

	/**
	 * Sets the marker size.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setMarkerSize(final IScope scope, final IExpression<?> expval) {
		this.setUseSize(scope, true);
		this.sizeexp = expval;

	}

	/**
	 * Gets the sizeexp.
	 *
	 * @return the sizeexp
	 */
	public IExpression<?> getSizeexp() { return sizeexp; }

	/**
	 * Sets the color exp.
	 *
	 * @param scope
	 *            the scope
	 * @param expval
	 *            the expval
	 */
	public void setColorExp(final IScope scope, final IExpression<?> expval) {
		this.setUseColorExp(scope, true);
		this.colorexp = expval;

	}

	/**
	 * Checks if is use size exp.
	 *
	 * @return true, if is use size exp
	 */
	public boolean isUseSizeExp() {
		if (this.sizeexp == null) return false;
		return true;
	}

	/**
	 * Sets the use color exp.
	 *
	 * @param scope
	 *            the scope
	 * @param b
	 *            the b
	 */
	public void setUseColorExp(final IScope scope, final boolean b) {
		this.useColorExp = b;

	}

	/**
	 * Checks if is use color exp.
	 *
	 * @return true, if is use color exp
	 */
	public boolean isUseColorExp() { return useColorExp; }

	/**
	 * Sets the marker bool.
	 *
	 * @param scope
	 *            the scope
	 * @param boolval
	 *            the boolval
	 */
	public void setMarkerBool(final IScope scope, final boolean boolval) {
		useMarker = boolval;
	}

	/**
	 * Sets the fill marker.
	 *
	 * @param scope
	 *            the scope
	 * @param boolval
	 *            the boolval
	 */
	public void setFillMarker(final IScope scope, final boolean boolval) {
		fillMarker = boolval;
	}

	/**
	 * Sets the use second Y axis.
	 *
	 * @param scope
	 *            the scope
	 * @param boolval
	 *            the boolval
	 */
	public void setUseSecondYAxis(final IScope scope, final boolean boolval) {
		useSecondYAxis = boolval;
	}

	/**
	 * Gets the use second Y axis.
	 *
	 * @param scope
	 *            the scope
	 * @return the use second Y axis
	 */
	public boolean getUseSecondYAxis(final IScope scope) {
		return useSecondYAxis;
	}

	/**
	 * Sets the show line.
	 *
	 * @param scope
	 *            the scope
	 * @param boolval
	 *            the boolval
	 */
	public void setShowLine(final IScope scope, final boolean boolval) {
		showLine = boolval;
	}

	/**
	 * Updatevalues.
	 *
	 * @param scope
	 *            the scope
	 * @param lastUpdateCycle
	 *            the last update cycle
	 */
	public void updatevalues(final IScope scope, final int lastUpdateCycle) {

	}

	/**
	 * Sets the use size.
	 *
	 * @param scope
	 *            the scope
	 * @param b
	 *            the b
	 */
	@Override
	public void setUseSize(final IScope scope, final boolean b) {
		this.setUseSize(b);
	}

	/**
	 * Creates the initial series.
	 *
	 * @param scope
	 *            the scope
	 */
	public void createInitialSeries(final IScope scope) {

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
		for (final Map.Entry<String, ChartDataSeries> seriepair : this.mySeries.entrySet()) {
			seriepair.getValue().savehistory(scope, history);
		}
	}

}
