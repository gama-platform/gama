/*******************************************************************************************************
 *
 * AgentDB.java, in gama.extension.database, is part of the source code of the GAMA modeling and simulation platform
 * (v.2026-12).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.database.gaml.species;

import java.sql.Connection;
import java.sql.SQLException;

import gama.annotations.action;
import gama.annotations.doc;
import gama.annotations.optional;
import gama.annotations.species;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.kernel.agent.IPopulation;
import gama.api.runtime.scope.IScope;
import gama.api.types.list.GamaListFactory;
import gama.api.types.list.IList;
import gama.api.types.map.IMap;
import gama.core.agent.GamlAgent;
import gama.dev.DEBUG;
import gama.extension.database.utils.sql.SqlConnection;
import gama.extension.database.utils.sql.SqlUtils;
import gama.extension.dataframe.IDataFrame;

/**
 * The Class AgentDB.
 */
/*
 * @Author TRUONG Minh Thai
 *
 * @Supervisors: Christophe Sibertin-BLANC Fredric AMBLARD Benoit GAUDOU
 *
 * species: The AgentDB is defined in this class. AgentDB supports the action - isConnected: returns true/false -
 * testConnection: tests the connection - close: closes the current connection - connect: makes a connection to DBMS. -
 * select: executeQuery to select data from DBMS via current connection. - executeUpdate: runs executeUpdate to
 * update/insert/delete/drop/create data on DBMS via current connection.
 *
 */
@species (
		name = "AgentDB",
		doc = @doc ("An abstract species that can be extended to provide agents with capabilities to access databases"))
@doc ("AgentDB is an abstract species that can be extended to provide agents with capabilities to access databases")
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class AgentDB extends GamlAgent {

	/** The conn. */
	private Connection conn = null;

	/** The sql conn. */
	private SqlConnection sqlConn = null;

	/** The is connection. */
	private boolean isConnection = false;

	/** The params. */
	private IMap<String, Object> params = null;

	/**
	 * Instantiates a new agent DB.
	 *
	 * @param s
	 *            the s
	 * @param index
	 *            the index
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public AgentDB(final IPopulation s, final int index) throws GamaRuntimeException {
		super(s, index);
	}

	/**
	 * Checks if is connected.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if is connected
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "isConnected",
			doc = @doc (
					value = "To check if connection to the server was successfully established or not.",
					returns = "Returns true if connection to the server was successfully established, otherwise, it returns false."))
	public boolean isConnected(final IScope scope) throws GamaRuntimeException {
		return isConnection;
	}

	/**
	 * Close.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "close",
			doc = @doc (
					value = "Close the established database connection.",
					returns = "Returns null if the connection was successfully closed, otherwise, it returns an error."))
	public Object close(final IScope scope) throws GamaRuntimeException {
		try {
			conn.close();
			isConnection = false;
		} catch (final SQLException e) {
			throw GamaRuntimeException.error("AgentDB.close error:" + e.toString(), scope);
		} catch (final NullPointerException npe) {
			if (conn == null) throw GamaRuntimeException
					.error("AgentDB.close error: cannot close a database connection that does not exist.", scope);
		}
		return null;

	}

	/**
	 * Connect DB.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	/*
	 * Make a connection to BDMS
	 *
	 * @syntax: do connect(params: ["dbtype"::"SQLSERVER", "url"::"host address", "port":: "port number",
	 * "database"::"database name", "user"::"user name", "passwd"::"password"]);
	 */
	@action (
			name = "connect",
			doc = @doc (
					value = "Establish a database connection.",
					returns = "Returns null if connection to the server was successfully established, otherwise, it returns an error."))
	public Object connectDB(final IScope scope, @doc ("Connection parameters") final IMap<String, Object> params)
			throws GamaRuntimeException {

		this.params = params;

		if (isConnection)
			throw GamaRuntimeException.error("AgentDB.connection error: a connection is already opened", scope);
		try {
			sqlConn = SqlUtils.createConnectionObject(scope, params);
			conn = sqlConn.connectDB();
			isConnection = true;
		} catch (final Exception e) {
			throw GamaRuntimeException.error("AgentDB.connect:" + e.toString(), scope);
		}
		return null;
		// ----------------------------------------------------------------------------------------------------------
	}

	/**
	 * Test connection.
	 *
	 * @param scope
	 *            the scope
	 * @return true, if successful
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	/*
	 * Test a connection to DBMS
	 *
	 * @syntax: do testConnection(params: ["dbtype"::"SQLSERVER", "url"::"host address", "port"::"port number",
	 * "database"::"database name", "user"::"user name", "passwd"::"password"]);
	 */
	@action (
			name = "testConnection",
			doc = @doc (
					value = "To test a database connection .",
					returns = "Returns true if connection to the server was successfully established, otherwise, it returns false."))
	public boolean testConnection(final IScope scope,
			@doc ("Connection parameters") final IMap<String, Object> params) throws GamaRuntimeException {
		try (final Connection conn = SqlUtils.createConnectionObject(scope, params).connectDB()) {
			if (conn == null) return false;
		} catch (final Exception e) {
			return false;
		}
		return true;
		// ---------------------------------------------------------------------------------------
	}

	/**
	 * Select.
	 *
	 * @param scope
	 *            the scope
	 * @return the i list
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	/*
	 * Make a connection to BDMS and execute the select statement
	 *
	 * @syntax: do select(select: "select string with question marks", values: values); // values is the list of values
	 * that replace the question marks.
	 *
	 * @return IList<IList<Object>>
	 */
	@action (
			name = "select",
			doc = @doc (
					value = "Make a connection to DBMS and execute the select statement.",
					returns = "Returns the result of the select statement as a dataframe."))
	public IDataFrame select(final IScope scope, @doc ("select string") final String select,
			@doc ("List of values that are used to replace question marks. Omitted, nil or empty means no parameters.") @optional final IList<Object> values)
			throws GamaRuntimeException {

		if (!isConnection) throw GamaRuntimeException.error("AgentDB.select: Connection was not established ", scope);
		try {
			return values != null && !values.isEmpty() ? sqlConn.executeQueryDB(scope, conn, select, values)
					: sqlConn.selectDB(scope, conn, select);
		} catch (final Exception e) {
			throw GamaRuntimeException.error("AgentDB.select: " + e.toString(), scope);
		}
	}

	/**
	 * Execute update.
	 *
	 * @param scope
	 *            the scope
	 * @return the int
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	/*
	 * - Make a connection to BDMS - Executes the SQL statement in this PreparedStatement object, which must be an SQL
	 * INSERT, UPDATE or DELETE statement; or an SQL statement that returns nothing, such as a DDL statement.
	 *
	 * @syntax: do executeUpdate(updateComm: "SQL statement string with question marks", values: values); // values is
	 * the list of values that replace the question marks.
	 */
	@action (
			name = "executeUpdate",
			doc = @doc (
					value = "- Make a connection to DBMS - Executes the SQL statement in this PreparedStatement object, which must be an SQL\n"
							+ "	 INSERT, UPDATE or DELETE statement; or an SQL statement that returns nothing, such as a DDL statement.",
					returns = "Returns the number of updated rows. "))
	public int executeUpdate(final IScope scope,
			@doc ("SQL commands such as Create, Update, Delete, Drop with question mark") final String updateComm,
			@doc ("List of values that are used to replace question mark. Omitted, nil or empty means no parameters.") @optional final IList<Object> values)
			throws GamaRuntimeException {

		if (!isConnection) throw GamaRuntimeException.error("AgentDB.select: Connection was not established ", scope);

		int row_count = -1;
		// get data
		try {
			if (values != null && !values.isEmpty()) {
				row_count = sqlConn.executeUpdateDB(scope, conn, updateComm, values);
			} else {
				row_count = sqlConn.executeUpdateDB(scope, conn, updateComm);
			}

		} catch (final Exception e) {
			e.printStackTrace();
			throw GamaRuntimeException.error("AgentDB.executeUpdate: " + e.toString(), scope);
		}
		if (DEBUG.IS_ON()) { DEBUG.OUT(updateComm + " was run"); }

		return row_count;
		// ----------------------------------------------------------------------------------------------------
	}

	/**
	 * Gets the paramater.
	 *
	 * @param scope
	 *            the scope
	 * @return the paramater
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "getParameter",
			args = {},
			doc = @doc (
					value = "Returns the list used parameters to make a connection to DBMS (dbtype, url, port, database, user and passwd).",
					returns = "Returns the list of used parameters to make a connection to DBMS. "))
	public Object getParamater(final IScope scope) throws GamaRuntimeException {
		return params;
	}

	/**
	 * Sets the parameter.
	 *
	 * @param scope
	 *            the scope
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@action (
			name = "setParameter",
			doc = @doc (
					value = "Sets the parameters to use in order to make a connection to the DBMS (dbtype, url, port, database, user and passwd).",
					returns = "null. "))
	public Object setParameter(final IScope scope,
			@doc ("Connection parameters") final IMap<String, Object> params) throws GamaRuntimeException {

		this.params = params;

		if (isConnection) {
			try {
				conn.close();
				isConnection = false;
			} catch (final SQLException e) {
				// e.printStackTrace();
				throw GamaRuntimeException.error("AgentDB.close error:" + e.toString(), scope);
			}
		}
		return null;
	}

	/**
	 * Insert.
	 *
	 * @param scope
	 *            the scope
	 * @return the int
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	/*
	 * Make a connection to BDMS and execute the insert statement
	 *
	 * @syntax: do insert(into: table_name, data: data);
	 *
	 * @return an integer
	 */
	@action (
			name = "insert",
			doc = @doc (
					value = "Inserts data into a table on the current connection. Accepts a dataframe (several rows, batched), a map (a single named-column row) or a list (a single positional row).",
					returns = "Returns the number of inserted rows. "))
	public int insert(final IScope scope, @doc ("Table name") final String into,
			@doc ("The data to insert. A dataframe inserts all its rows in a single batch (columns = dataframe column names). A map inserts a single row (keys = columns, values = values). A list inserts a single row, one value per column in the table's declaration order.") final Object data)
			throws GamaRuntimeException {

		if (!isConnection) throw GamaRuntimeException.error("AgentDB.insert: Connection was not established ", scope);
		return switch (data) {
			case IDataFrame df -> sqlConn.insertDB(scope, conn, into, df);
			case IMap map -> {
				final IList<Object> cols = GamaListFactory.create();
				cols.addAll(map.getKeys());
				final IList<Object> values = GamaListFactory.create();
				values.addAll(map.getValues());
				yield sqlConn.insertDB(scope, conn, into, cols, values);
			}
			case IList values -> sqlConn.insertDB(scope, conn, into, values);
			case null, default -> throw GamaRuntimeException.error(
					"AgentDB.insert: the 'data' argument must be a dataframe, a map or a list, " + "but was " + data,
					scope);
		};
	}
	// -----------------------------------------------------------------------------------------------------
}
