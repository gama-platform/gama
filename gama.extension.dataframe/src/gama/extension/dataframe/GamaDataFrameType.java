/*******************************************************************************************************
 *
 * GamaDataFrameType.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.dataframe;

import gama.annotations.doc;
import gama.annotations.type;
import gama.annotations.support.IConcept;
import gama.annotations.support.ISymbolKind;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.types.GamaContainerType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.ITypesManager;
import gama.api.gaml.types.Types;
import gama.api.runtime.scope.IScope;

/**
 * Type representing tabular data (dataframes) in GAML.
 *
 * <p>
 * A dataframe stores tabular data with named columns. It is a container type keyed by column name (String) and
 * containing Object values. Dataframes can be created from CSV, Excel, or JSON files, or constructed programmatically.
 * </p>
 *
 * @author GAMA Team
 * @see IDataFrame
 * @see GamaDataFrame
 * @see GamaDataFrameFactory
 */
@type (
		name = IDataframeConstants.NAME,
		id = IDataframeConstants.ID,
		wraps = { IDataFrame.class },
		kind = ISymbolKind.REGULAR,
		concept = { IConcept.TYPE, IConcept.CONTAINER, IDataframeConstants.CONCEPT },
		doc = @doc ("Tabular data with named columns, addressed by column name and indexed by row position. Dataframes can be loaded from CSV, Excel, JSON, Parquet or Avro files, from databases, or built programmatically."))
public class GamaDataFrameType extends GamaContainerType<IDataFrame> {

	/**
	 * Constructs a new dataframe type with the specified types manager.
	 *
	 * @param typesManager
	 *            the types manager that owns this type
	 */
	public GamaDataFrameType(final ITypesManager typesManager) {
		super(typesManager);
	}

	@Override
	@doc ("Casts the operand into a dataframe. If already a dataframe, returns it (or a copy). Lists of lists and maps can be converted. In a list, the first row supplies column names and every row must be a non-nil list; otherwise an error is raised. In a map, keys must be non-nil strings and values must be non-nil lists. The first column determines the row count; shorter columns are padded with nil and excess values in longer columns are ignored. An empty list or map creates an empty dataframe with no columns.")
	public IDataFrame cast(final IScope scope, final Object obj, final Object param, final IType<?> keyType,
			final IType<?> contentType, final boolean copy) throws GamaRuntimeException {
		return GamaDataFrameFactory.castToDataframe(scope, obj, copy);
	}

	@Override
	public IType<?> getKeyType() { return Types.STRING; }

	/**
	 * The contents of a dataframe are its rows, each one being a map (column name -&gt; value): this is what the
	 * iterators ('loop over:', 'where', 'collect'...) go through. Accessing a column with df["name"] is typed apart,
	 * as a list, by the 'internal_at' operator of {@link DataFrameOperators}.
	 */
	@Override
	public IType<?> getContentType() { return Types.MAP; }

	@Override
	public IType<?> contentsTypeIfCasting(final IExpression<?> exp) {
		return Types.MAP;
	}

	@Override
	public IType<?> keyTypeIfCasting(final IExpression<?> exp) {
		return Types.STRING;
	}

	@Override
	public boolean canCastToConst() {
		return false;
	}
}
