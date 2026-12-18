/*******************************************************************************************************
 *
 * IScope.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.runtime.scope;

import gama.api.gaml.statements.IStatement;

import java.io.Closeable;
import java.util.EnumSet;
import java.util.Map;

import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.ITypesManager;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulationFactory;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.IClock;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IModelSpecies;
import gama.api.runtime.IExecutable;
import gama.api.runtime.IStepable;
import gama.api.types.list.IList;
import gama.api.types.topology.ITopology;
import gama.api.ui.IGui;
import gama.api.ui.displays.IGraphics;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.utils.benchmark.IBenchmarkable;
import gama.api.utils.random.IRandom;
import gama.api.utils.server.IServerConfiguration;

/**
 * The IScope interface represents the execution context in the GAMA modeling and simulation platform. It provides a
 * complete environment for the execution of statements, expressions, and actions by agents within a simulation. An
 * IScope instance maintains the state of execution, manages access to agents and variables, handles control flow, and
 * provides utilities for simulation operations.
 *
 * <p>
 * A scope is hierarchical in nature and typically associated with an agent. It maintains various stacks (agents,
 * symbols, attributes) that define the execution context. Scopes can be copied to create nested contexts while
 * preserving the parent context.
 * </p>
 *
 * <p>
 * Key responsibilities:
 * </p>
 * <ul>
 * <li>Execution state management: Controls the pause, interruption, tracing, and error reporting states</li>
 * <li>Agent context: Maintains the current agent stack and provides access to the agent hierarchy</li>
 * <li>Variable access: Provides a mechanism to access and modify agent, local, and global variables</li>
 * <li>Execution flow: Manages execution of statements and evaluation of expressions</li>
 * <li>Flow control: Handles special flow control statuses like BREAK, CONTINUE, RETURN, DIE</li>
 * <li>Runtime utilities: Provides access to random generators, GUI, clock, and other platform services</li>
 * </ul>
 *
 * <p>
 * IScope is a central element in GAMA's architecture, acting as the bridge between the model specification (in GAML)
 * and its execution in the platform. Every statement execution, expression evaluation, or agent action occurs within a
 * scope that provides the complete context needed for execution.
 * </p>
 */
@SuppressWarnings ({ "rawtypes" })
public interface IScope extends Closeable, IBenchmarkable {

	/**
	 * Predefined set of flow statuses that interrupt the normal sequential execution flow. These statuses signal
	 * special execution paths like loop breaks, returns from actions, or agent termination.
	 */
	EnumSet<FlowStatus> INTERRUPTING_STATUSES =
			EnumSet.of(FlowStatus.BREAK, FlowStatus.RETURN, FlowStatus.CONTINUE, FlowStatus.DIE, FlowStatus.DISPOSE);

	/**
	 * Removes all contextual information from the scope, effectively resetting its state. This includes clearing agent
	 * stacks, variables, symbols, and other temporary data.
	 */
	void clear();

	/**
	 * Closes this scope, releasing any resources it holds. The default implementation simply calls {@link #clear()}.
	 */
	@Override
	default void close() {
		clear();
	}

	/**
	 * Suspends execution when user input or interaction is required.
	 *
	 * @param b
	 *            true to put the scope on hold, false to release it
	 */
	void setOnUserHold(boolean b);

	/**
	 * Checks if the scope is waiting for user input or interaction.
	 *
	 * @return true if the scope is on hold for user input, false otherwise
	 */
	boolean isOnUserHold();

	/**
	 * Checks if execution in this scope is paused.
	 *
	 * @return true if execution is paused, false otherwise
	 */
	boolean isPaused();

	/**
	 * Disables error reporting during execution, causing exceptions to be suppressed. This is useful for operations
	 * that may generate controlled or expected errors.
	 */
	void disableErrorReporting();

	/**
	 * Enables error reporting during execution, allowing exceptions to be raised and handled. This is the default
	 * behavior for normal execution.
	 */
	void enableErrorReporting();

	/**
	 * Checks if error reporting is currently enabled for this scope.
	 *
	 * @return true if errors will be reported, false if they will be suppressed
	 */
	boolean reportErrors();

	/**
	 * Enables or disables execution tracing. When tracing is enabled, the scope will output information about each
	 * execution step for debugging purposes.
	 *
	 * @param trace
	 *            true to enable tracing, false to disable it
	 */
	void setTrace(boolean trace);

	/** Returns true when statement execution tracing is currently active on this scope. */
	default boolean isTracing() {
		return false;
	}

	/**
	 * Returns the name of this scope, which is typically used for identification and debugging purposes.
	 *
	 * @return The scope's name
	 */
	String getName();

	/**
	 * Returns the name to use for benchmarking purposes. The default implementation returns the same value as
	 * {@link #getName()}.
	 *
	 * @return The name to use in benchmark reports
	 */
	@Override
	default String getNameForBenchmarks() { return getName(); }

	/**
	 * Creates a new scope that is a copy of this one, with an additional name component, that can be used by another
	 * thread. If the current thread is the one executing in this scope, the copy shares its local variables (whose
	 * accesses become synchronized) and its agent stack, like a {@link #fork(String)}. Otherwise, as this scope can be
	 * in use by its own thread, the copy only shares its root agent and services (topology, gui...). Copies should be
	 * cleared (e.g. with try-with-resources or {@code GAMA.releaseScope()}) when no longer used: the frames they share
	 * remain retained (and their accesses synchronized) until then.
	 *
	 * @param additionalName
	 *            Name to append to the current scope name
	 * @return A new IScope instance
	 */
	IScope copy(String additionalName);

	/**
	 * Creates a new scope that shares the local variables (whose accesses become synchronized) and the agent stack of
	 * this one, whatever the current thread. Used for the parallel execution of agents, where the forks are executed by
	 * other threads while the thread executing in this scope waits for them. Must not be used if this scope can be
	 * concurrently used by another thread. The fork must be cleared after its execution and all its child tasks have
	 * finished; this releases the enclosing frames so that they no longer require synchronization when no other fork or
	 * copy uses them.
	 *
	 * @param additionalName
	 *            Name to append to the current scope name
	 * @return A new IScope instance sharing the local variables and agent stack of this scope
	 */
	default IScope fork(final String additionalName) {
		return copy(additionalName);
	}

	/**
	 * Creates a new scope that shares neither the local variables nor the agent stack of this one, whatever the current
	 * thread: only its root agent and services (topology, gui...). To be used for long-lived copies, which would
	 * otherwise retain (and synchronize the accesses to) the frames of this scope until they are cleared.
	 *
	 * @param additionalName
	 *            Name to append to the current scope name
	 * @return A new IScope instance independent from the local variables and agent stack of this scope
	 */
	default IScope detachedCopy(final String additionalName) {
		return copy(additionalName);
	}

	/**
	 * Declares that the current thread is, from now on, the one executing in this scope, so that its copies made by
	 * this thread can share its local variables. Called by the thread dedicated to a simulation when it starts, as the
	 * scope of the simulation is created by another thread. Has no effect if the scope is executing a statement.
	 */
	default void bindToCurrentThread() {}

	/**
	 * Creates a new graphics-enabled scope that is a copy of this one, with an additional name. The resulting scope
	 * supports graphical operations through the IGraphicsScope interface.
	 *
	 * @param additionalName
	 *            Name to append to the current scope name
	 * @return A new IGraphicsScope instance that shares context with this scope
	 */
	IGraphicsScope copyForGraphics(String additionalName);

	/**
	 * Checks if execution in this scope has been interrupted.
	 *
	 * @return true if execution has been interrupted, false otherwise
	 */
	boolean interrupted();

	/**
	 * Pushes a symbol onto the execution context stack, creating a new execution context. Symbols represent GAML
	 * elements like statements, variables, or outputs.
	 *
	 * @param symbol
	 *            The symbol to push onto the context stack
	 */
	void push(ISymbol symbol);

	/**
	 * Removes a symbol from the execution context stack, reverting to the previous context. Should be called after
	 * execution of the symbol's code is complete.
	 *
	 * @param symbol
	 *            The symbol to remove from the context stack
	 */
	void pop(ISymbol symbol);

	/**
	 * Sets the current executing symbol without pushing it onto the stack. This is used for temporary symbol changes
	 * that don't require a new context.
	 *
	 * @param symbol
	 *            The symbol to set as the current executing symbol
	 */
	void setCurrentSymbol(ISymbol symbol);

	/**
	 * Returns the symbol that is currently being executed in this scope.
	 *
	 * @return The current executing symbol, or null if no symbol is executing
	 */
	ISymbol getCurrentSymbol();

	/**
	 * Pushes a map of attributes onto the attribute stack. This is typically used when reading data from external
	 * sources like files or databases.
	 *
	 * @param values
	 *            The map of attribute names to values
	 */
	void pushReadAttributes(Map values);

	/**
	 * Retrieves and removes the top map of attributes from the attribute stack.
	 *
	 * @return The map that was at the top of the stack
	 */
	Map popReadAttributes();

	/**
	 * Retrieves the top map of attributes from the stack without removing it.
	 *
	 * @return The map at the top of the stack
	 */
	Map peekReadAttributes();

	/**
	 * Sets the value of a temporary variable used within iterators, such as the 'each' variable. These variables
	 * provide access to the current element in an iteration.
	 *
	 * @param name
	 *            The name of the temporary variable
	 * @param value
	 *            The value to assign to the variable
	 */
	void setEach(String name, Object value);

	/**
	 * Returns the value of a temporary variable used within iterators.
	 *
	 * @param each
	 *            The name of the temporary variable
	 * @return The current value of the temporary variable
	 */
	Object getEach(String each);

	/**
	 * Returns the root or top-level agent in the agent hierarchy for this scope. This is typically the experiment agent
	 * that manages the simulation.
	 *
	 * @return The top-level agent
	 */
	ITopLevelAgent getRoot();

	/**
	 * Returns the simulation agent associated with this scope. The simulation agent manages the world and all the
	 * agents within it.
	 *
	 * @return The simulation agent
	 */
	ISimulationAgent getSimulation();

	/**
	 * Returns the experiment agent associated with this scope. The experiment agent manages the simulation and provides
	 * access to experiment parameters.
	 *
	 * @return The experiment agent
	 */
	IExperimentAgent getExperiment();

	/**
	 * Removes an agent from the agent stack, reverting to the previous agent context. Should be called after execution
	 * in the agent's context is complete.
	 *
	 * @param iAgent
	 *            The agent to remove from the stack
	 */
	void pop(IObject iAgent);

	/**
	 * Pushes an agent onto the agent stack, making it the current agent context. Subsequent operations will be executed
	 * in the context of this agent.
	 *
	 * @param iAgent
	 *            The agent to push onto the stack
	 * @return true if the agent was successfully pushed, false otherwise
	 */
	boolean push(IObject agent);

	/**
	 * Returns the agent that is currently at the top of the agent stack, representing the immediate execution context.
	 *
	 * @return The current agent
	 */
	IAgent getAgent();

	/**
	 * Returns a copy of the entire agent stack, representing the chain of agent contexts. The first element is the root
	 * agent, and the last element is the current agent.
	 *
	 * @return Array of agents in the stack, from root to current
	 */
	IAgent[] getAgentsStack();

	/**
	 * Returns the random number generator associated with this scope. This generator is used for all stochastic
	 * operations within the scope.
	 *
	 * @return The random number generator
	 */
	IRandom getRandom();

	/**
	 * Returns the GUI interface associated with this scope. This provides access to user interface components and user
	 * interaction.
	 *
	 * @return The GUI interface
	 */
	IGui getGui();

	/**
	 * Returns the simulation clock associated with this scope. The clock manages time progression and scheduling in the
	 * simulation.
	 *
	 * @return The simulation clock
	 */
	IClock getClock();

	/**
	 * Returns the current topology associated with this scope. The topology defines the spatial relationships between
	 * agents.
	 *
	 * @return The current topology
	 */
	ITopology getTopology();

	/**
	 * Sets the current topology for this scope.
	 *
	 * @param topology
	 *            The topology to set
	 * @return The topology that was previously set on this scope (nil if the one of the current agent was in use), to
	 *         be passed back in order to restore the previous state
	 */
	ITopology setTopology(ITopology topology);

	/**
	 * Executes a statement in the context of the current agent.
	 *
	 * @param executable
	 *            The statement to execute
	 * @return The result of the execution
	 */
	default IExecutionResult execute(final IExecutable executable) {
		return execute(executable, getCurrentObjectOrAgent(), null);
	}

	/** Sentinel returned by {@link #executeInCurrentContext(IStatement)} when execution fails or is interrupted. */
	Object EXECUTION_FAILED = new Object();

	/**
	 * Executes a statement in the current agent context without allocating an {@link IExecutionResult} wrapper.
	 *
	 * @param statement
	 *            the statement to execute
	 * @return the raw statement return value, or {@link #EXECUTION_FAILED} if execution failed or was interrupted
	 */
	default Object executeInCurrentContext(final IStatement statement) {
		final IExecutionResult result = execute(statement);
		return result.passed() ? result.getValue() : EXECUTION_FAILED;
	}

	/**
	 * Resets the current loop execution frame in place if unshared, or pushes a fresh one if retained by a fork/copy.
	 *
	 * @param loopSymbol
	 *            the owning loop symbol
	 * @param varName
	 *            optional loop variable name
	 * @param value
	 *            optional loop variable value
	 */
	default void resetLoopContext(final ISymbol loopSymbol, final String varName, final Object value) {
		pop(loopSymbol);
		push(loopSymbol);
		if (varName != null) { setVarValue(varName, value, true); }
	}

	/** Execute a draw whose return value is consumed by the graphics' aspect envelope, not by the caller. */
	default boolean executeDraw(final IStatement.Draw statement) {
		return execute(statement).passed();
	}

	/**
	 * Executes a statement in the context of the current agent with the specified arguments.
	 *
	 * @param executable
	 *            The statement to execute
	 * @param args
	 *            The arguments to pass to the statement
	 * @return The result of the execution
	 */
	default IExecutionResult execute(final IExecutable executable, final Arguments args) {
		return execute(executable, getCurrentObjectOrAgent(), args);
	}

	/**
	 * Executes a statement in the context of the specified agent with the specified arguments.
	 *
	 * @param executable
	 *            The statement to execute
	 * @param agent
	 *            The agent in whose context to execute the statement
	 * @param args
	 *            The arguments to pass to the statement
	 * @return The result of the execution
	 */
	default IExecutionResult execute(final IExecutable executable, final IObject agent, final Arguments args) {
		return execute(executable, agent, false, args);
	}

	/**
	 * Executes a statement on a target and returns the raw value directly without wrapping in {@link IExecutionResult}.
	 * Returns {@code null} if execution fails or cannot continue.
	 */
	default Object executeValue(final IExecutable executable, final IObject target,
			final boolean useTargetScopeForExecution, final Arguments args) {
		return execute(executable, target, useTargetScopeForExecution, args).getValue();
	}

	/**
	 * Executes a statement on a target and returns only whether execution succeeded, avoiding {@link IExecutionResult}
	 * wrapper allocation when the return value is discarded.
	 */
	default boolean executePassed(final IExecutable executable, final IObject target, final Arguments args) {
		return execute(executable, target, false, args).passed();
	}

	/**
	 * Evaluates an expression in the context of the specified agent.
	 *
	 * @param expr
	 *            The expression to evaluate
	 * @param agent
	 *            The agent in whose context to evaluate the expression
	 * @return The result of the evaluation
	 * @throws GamaRuntimeException
	 *             If an error occurs during evaluation
	 */
	IExecutionResult evaluate(IExpression<?> expr, IObject agent) throws GamaRuntimeException;

	/**
	 * Evaluates an expression in the context of the specified target and returns the raw value directly without
	 * allocating an {@link IExecutionResult} wrapper in the runtime scope. Returns {@code null} for {@code nil} or when
	 * evaluation fails; use {@link #evaluate(IExpression, IObject)} to distinguish the two.
	 */
	@SuppressWarnings ("unchecked") // evaluate() wraps the result of expr.value() in a non-generic execution result.
	default <T> T evaluateValue(final IExpression<T> expr, final IObject agent) throws GamaRuntimeException {
		final IExecutionResult result = evaluate(expr, agent);
		return result.passed() ? (T) result.getValue() : null;
	}

	/**
	 * Returns the value of a local or temporary variable of the current execution context (e.g. a variable declared in
	 * an action or a statement, or an argument). Agent attributes and global variables are not read: use
	 * {@code agent.getAttribute(scope, name)} or {@link #getGlobalVarValue(String)}.
	 *
	 * @param varName
	 *            The name of the variable
	 * @return The value of the variable, or null if it doesn't exist
	 */
	Object getVarValue(String varName);

	/**
	 * Returns the value of a variable of a specific agent.
	 *
	 * @param agent
	 *            The agent whose variable to access
	 * @param name
	 *            The name of the variable
	 * @return The value of the agent's variable
	 * @throws GamaRuntimeException
	 *             If the variable doesn't exist or cannot be accessed
	 * @deprecated use {@code agent.getAttribute(scope, name)}. This method pushes the agent on the scope, returns null
	 *             for a dead agent, and falls back to the host of the agent when the name is not declared.
	 */
	@Deprecated
	Object getAgentVarValue(IObject agent, String name) throws GamaRuntimeException;

	/**
	 * Sets the value of a variable of a specific agent.
	 *
	 * @param agent
	 *            The agent whose variable to modify
	 * @param name
	 *            The name of the variable
	 * @param v
	 *            The new value for the variable
	 * @throws GamaRuntimeException
	 *             If the variable doesn't exist or cannot be modified
	 * @deprecated use {@code agent.setAttribute(scope, name, v)}. This method pushes the agent on the scope, does
	 *             nothing for a dead agent, and falls back to the host of the agent when the name is not declared.
	 */
	@Deprecated
	void setAgentVarValue(IObject agent, String name, Object v) throws GamaRuntimeException;

	/**
	 * Sets an already resolved variable belonging to the target, retaining the usual scope and setter semantics.
	 *
	 * @deprecated use {@code agent.setAttribute(scope, variable.getName(), value)}, or {@link IVariable#setVal} when
	 *             the variable is already resolved.
	 */
	@Deprecated
	default void setAgentVariableValue(final IObject agent, final IVariable variable, final Object value) {
		setAgentVarValue(agent, variable.getName(), value);
	}

	/**
	 * Returns the value of a declared attribute resolved from the current target and its hosts, rather than the fixed
	 * root of the scope. The search stops at simulation/experiment boundaries. Lexical temporary variables are managed
	 * separately by {@link #getVarValue(String)}. An ordinary experiment scope never delegates to a selected
	 * simulation; configuration values require an explicit parameter evaluation context. Both unqualified agent
	 * attributes and global variable expressions use this lookup.
	 *
	 * @param name
	 *            The name of the global variable
	 * @return The value of the global variable
	 * @throws GamaRuntimeException
	 *             If the variable doesn't exist or cannot be accessed
	 */
	Object getGlobalVarValue(String name) throws GamaRuntimeException;

	/**
	 * Checks if this scope has access to a global variable with the specified name.
	 *
	 * @param name
	 *            The name of the global variable
	 * @return true if the scope has access to the variable, false otherwise
	 */
	boolean hasAccessToGlobalVar(String name);

	/**
	 * Sets a global variable using the same ownership lookup as {@link #getGlobalVarValue(String)}.
	 *
	 * @param name
	 *            The name of the global variable
	 * @param v
	 *            The new value for the variable
	 * @throws GamaRuntimeException
	 *             If the variable doesn't exist or cannot be modified
	 */
	void setGlobalVarValue(String name, Object v) throws GamaRuntimeException;

	/**
	 * Sets the value of a local or temporary variable of the current execution context. Agent attributes and global
	 * variables are not written: use {@code agent.setAttribute(scope, name, value)} or
	 * {@link #setGlobalVarValue(String, Object)}. By default, variables defined in outer scopes can be modified.
	 *
	 * @param varName
	 *            The name of the variable
	 * @param val
	 *            The new value for the variable
	 */
	default void setVarValue(final String varName, final Object val) {
		setVarValue(varName, val, false);
	}

	/**
	 * Sets the value of a local or temporary variable of the current execution context, with control over the frame in
	 * which it is set.
	 *
	 * @param varName
	 *            The name of the variable
	 * @param val
	 *            The new value for the variable
	 * @param localScopeOnly
	 *            If true, only variables defined in this scope will be modified; if false, variables in outer scopes
	 *            can also be modified
	 */
	void setVarValue(String varName, Object val, boolean localScopeOnly);

	/**
	 * Saves all variable values from this scope into the provided map. This is typically used to capture the state of
	 * the scope for later restoration.
	 *
	 * @param varsToSave
	 *            The map in which to save the variable values
	 */
	void saveAllVarValuesIn(Map<String, Object> varsToSave);

	/**
	 * Removes all variables defined in this scope. This effectively clears the local variable context.
	 */
	void removeAllVars();

	/**
	 * Adds a new variable with the specified value to this scope.
	 *
	 * @param varName
	 *            The name of the variable to add
	 * @param val
	 *            The value to assign to the variable
	 */
	void addVarWithValue(String varName, Object val);

	/*
	 * Argument getters. Only the arguments actually supplied by the caller are stacked, so an optional argument may be
	 * missing. All the getters below follow the same rules: a missing argument yields the default value passed by the
	 * caller, or null when there is none; a supplied argument (including an explicit nil) is converted with the GAML
	 * conversion of the requested type, whose exceptions are propagated. Use hasArg(String) to distinguish a missing
	 * argument from an explicit nil. Callers that unbox the result into a primitive must therefore provide a default.
	 */

	/**
	 * Returns the value of an argument, converted to the given GAML type.
	 *
	 * @param string
	 *            the name of the argument
	 * @param type
	 *            the GAML type to convert the value to
	 * @return the converted value, or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	<T> T getArg(String string, IType<T> type) throws GamaRuntimeException;

	/**
	 * Returns the raw value of an argument, without any conversion.
	 *
	 * @param string
	 *            the name of the argument
	 * @return the supplied value, or null if the argument has not been supplied
	 */
	Object getArg(String string);

	/**
	 * Returns the value of an argument converted to the GAML type of the default value ({@link gama.api.gaml.types.GamaType#of(Object)}),
	 * or the default value if the argument has not been supplied. A null default leaves the value unconverted. Note
	 * that an {@code int} passed here is a default value, not a type id: use {@link #getArg(String, IType)} to convert to
	 * a type.
	 *
	 * @param string
	 *            the name of the argument
	 * @param def
	 *            the value to return if the argument has not been supplied
	 * @return the converted value, or {@code def}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	<T> T getArg(String string, T def) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to the given GAML type, or the default value if the argument has not
	 * been supplied.
	 *
	 * @param string
	 *            the name of the argument
	 * @param type
	 *            the GAML type to convert the value to
	 * @param defaultValue
	 *            the value to return if the argument has not been supplied
	 * @return the converted value, or {@code defaultValue}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	default <T> T getArg(final String string, final IType<T> type, final T defaultValue) {
		if (hasArg(string)) return getArg(string, type);
		return defaultValue;
	}

	/**
	 * Returns the value of an argument converted to an int.
	 *
	 * @param string
	 *            the name of the argument
	 * @return the converted value (0 for an explicit nil), or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Integer getIntArg(String string) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to an int, or the default value if it has not been supplied.
	 *
	 * @param string
	 *            the name of the argument
	 * @param def
	 *            the value to return if the argument has not been supplied
	 * @return the converted value (0 for an explicit nil), or {@code def}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Integer getIntArg(String string, Integer def) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a float.
	 *
	 * @param string
	 *            the name of the argument
	 * @return the converted value (0.0 for an explicit nil), or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Double getFloatArg(String string) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a float, or the default value if it has not been supplied.
	 *
	 * @param string
	 *            the name of the argument
	 * @param def
	 *            the value to return if the argument has not been supplied
	 * @return the converted value (0.0 for an explicit nil), or {@code def}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Double getFloatArg(String string, Double def) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a list.
	 *
	 * @param <T>
	 *            the Java type of the list elements
	 * @param string
	 *            the name of the argument
	 * @return the converted value (null for an explicit nil), or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	<T> IList<T> getListArg(String string) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a string.
	 *
	 * @param string
	 *            the name of the argument
	 * @return the converted value (null for an explicit nil), or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	String getStringArg(String string) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a string, or the default value if it has not been supplied.
	 *
	 * @param string
	 *            the name of the argument
	 * @param def
	 *            the value to return if the argument has not been supplied
	 * @return the converted value (null for an explicit nil), or {@code def}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	String getStringArg(String string, String def) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a bool.
	 *
	 * @param string
	 *            the name of the argument
	 * @return the converted value (false for an explicit nil), or null if the argument has not been supplied
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Boolean getBoolArg(String string) throws GamaRuntimeException;

	/**
	 * Returns the value of an argument converted to a bool, or the default value if it has not been supplied.
	 *
	 * @param string
	 *            the name of the argument
	 * @param def
	 *            the value to return if the argument has not been supplied
	 * @return the converted value (false for an explicit nil), or {@code def}
	 * @throws GamaRuntimeException
	 *             if the supplied value cannot be converted
	 */
	Boolean getBoolArg(String string, Boolean def) throws GamaRuntimeException;

	/**
	 * Checks whether an argument has been supplied, possibly with an explicit nil value.
	 *
	 * @param string
	 *            the name of the argument
	 * @return true if the argument has been supplied, false otherwise
	 */
	boolean hasArg(String string);

	/**
	 * Returns the GAML type with the specified name.
	 *
	 * @param name
	 *            The name of the type
	 * @return The GAML type, or null if no type with that name exists
	 */
	IType getType(final String name);

	/**
	 * Returns the model associated with this scope. The model represents the entire GAML model being executed.
	 *
	 * @return The model
	 */
	IModelSpecies getModel();

	/**
	 * Sets the current flow status for this scope. The flow status controls how execution proceeds, including special
	 * flow control operations like breaks, returns, and agent death.
	 *
	 * @param status
	 *            The flow status to set
	 */
	void setFlowStatus(FlowStatus status);

	/**
	 * Initializes an agent that implements the IStepable interface. This is typically called when the agent is created.
	 *
	 * @param agent
	 *            The agent to initialize
	 * @return The result of the initialization
	 */
	IExecutionResult init(final IStepable agent);

	/**
	 * Executes one simulation step for an agent that implements the IStepable interface.
	 *
	 * @param agent
	 *            The agent to step
	 * @return The result of the step execution
	 */
	IExecutionResult step(final IStepable agent);

	/**
	 * Initializes an agent. This is typically called when the agent is created.
	 *
	 * @param agent
	 *            The agent to initialize
	 * @return The result of the initialization
	 */
	IExecutionResult init(final IAgent agent);

	/**
	 * Executes one simulation step for an agent.
	 *
	 * @param agent
	 *            The agent to step
	 * @return The result of the step execution
	 */
	IExecutionResult step(final IAgent agent);

	/**
	 * Pushes a set of arguments onto the argument stack, evaluating them in the context of their own caller (if any).
	 * These arguments can later be accessed using the getArg methods.
	 *
	 * @param actualArgs
	 *            The arguments to push
	 */
	default void stackArguments(final Arguments actualArgs) {
		if (actualArgs != null) { stackArguments(actualArgs, actualArgs.getCaller()); }
	}

	/**
	 * Pushes a set of arguments onto the argument stack, evaluating them in the context of the caller (if not null).
	 * These arguments can later be accessed using the getArg methods.
	 *
	 * @param actualArgs
	 *            The arguments to push
	 * @param caller
	 *            the object in the context of which the arguments are evaluated (may be null)
	 */
	void stackArguments(Arguments actualArgs, IObject caller);

	/**
	 * Prepares a call: the invocation will be returned by the next call to {@link #takeInvocation(IExecutable)} with
	 * its executable.
	 *
	 * @param invocation
	 *            the invocation (or null to clear the pending one)
	 * @return the invocation that was pending before (may be null), so that callers can restore it
	 */
	Invocation setInvocation(Invocation invocation);

	/**
	 * Returns and clears the pending invocation of the executable, if any. Executables that accept arguments (or need
	 * to know their caller) call it once, at the beginning of their execution.
	 *
	 * @param executable
	 *            the executable being executed
	 * @return its pending invocation, or null if it has not been called through this scope
	 */
	Invocation takeInvocation(IExecutable executable);

	/**
	 * Updates an agent. This is typically called during the simulation update phase.
	 *
	 * @param agent
	 *            The agent to update
	 * @return The result of the update
	 */
	IExecutionResult update(IAgent agent);

	/**
	 * Returns the current execution context, which contains information about the execution environment, including
	 * variables and their values.
	 *
	 * @return The execution context
	 */
	IExecutionContext getExecutionContext();

	/**
	 * Replaces the current execution context with the given one. This allows external code (e.g. the interactive
	 * console) to inject a persistent execution context so that variable declarations survive across commands.
	 *
	 * @param context
	 *            the execution context to install, must not be null
	 */
	default void setExecutionContext(final IExecutionContext context) {}

	/**
	 * Checks if this scope is in try mode, which affects how errors are handled.
	 *
	 * @return true if the scope is in try mode, false otherwise
	 */
	boolean isInTryMode();

	/**
	 * Enables try mode for this scope, changing how errors are handled. In try mode, errors may be caught and handled
	 * rather than propagating.
	 */
	void enableTryMode();

	/**
	 * Disables try mode for this scope, reverting to normal error handling.
	 */
	void disableTryMode();

	/**
	 * Sets the current error that occurred during execution in this scope.
	 *
	 * @param g
	 *            The error that occurred
	 */
	void setCurrentError(GamaRuntimeException g);

	/**
	 * Returns the current error that occurred during execution in this scope.
	 *
	 * @return The current error, or null if no error has occurred
	 */
	GamaRuntimeException getCurrentError();

	/**
	 * Checks if this scope supports graphical operations.
	 *
	 * @return true if the scope is graphical, false otherwise
	 */
	default boolean isGraphics() { return false; }

	/**
	 * Executes a statement on an agent with control over scope usage and arguments. This is the most general form of
	 * execution, used by other execute methods.
	 *
	 * @param statement
	 *            The statement to execute
	 * @param target
	 *            The agent in whose context to execute the statement
	 * @param useTargetScopeForExecution
	 *            If true, use the target agent's scope; if false, use this scope
	 * @param args
	 *            The arguments to pass to the statement
	 * @return The result of the execution
	 */
	IExecutionResult execute(IExecutable statement, IObject target, boolean useTargetScopeForExecution, Arguments args);

	/**
	 * Retrieves and clears the BREAK flow status.
	 *
	 * @return The BREAK flow status if it was set, null otherwise
	 */
	default FlowStatus getAndClearBreakStatus() { return getAndClearFlowStatus(FlowStatus.BREAK); }

	/**
	 * Retrieves and clears the CONTINUE flow status.
	 *
	 * @return The CONTINUE flow status if it was set, null otherwise
	 */
	default FlowStatus getAndClearContinueStatus() { return getAndClearFlowStatus(FlowStatus.CONTINUE); }

	/**
	 * Retrieves and clears the RETURN flow status.
	 *
	 * @return The RETURN flow status if it was set, null otherwise
	 */
	default FlowStatus getAndClearReturnStatus() { return getAndClearFlowStatus(FlowStatus.RETURN); }

	/**
	 * Retrieves and clears the DIE flow status.
	 *
	 * @return The DIE flow status if it was set, null otherwise
	 */
	default FlowStatus getAndClearDeathStatus() { return getAndClearFlowStatus(FlowStatus.DIE); }

	/**
	 * Retrieves and clears a specific flow status.
	 *
	 * @param comparison
	 *            The flow status to check for and clear
	 * @return The flow status if it was set, null otherwise
	 */
	FlowStatus getAndClearFlowStatus(final FlowStatus comparison);

	/**
	 * Sets the flow status to BREAK, which signals to break out of a loop.
	 */
	default void setBreakStatus() {
		setFlowStatus(FlowStatus.BREAK);
	}

	/**
	 * Sets the flow status to CONTINUE, which signals to skip to the next iteration of a loop.
	 */
	default void setContinueStatus() {
		setFlowStatus(FlowStatus.CONTINUE);
	}

	/**
	 * Sets the flow status to RETURN, which signals to return from an action.
	 */
	default void setReturnStatus() {
		setFlowStatus(FlowStatus.RETURN);
	}

	/**
	 * Sets the flow status to DIE, which signals that the agent should die.
	 */
	default void setDeathStatus() {
		setFlowStatus(FlowStatus.DIE);
	}

	/**
	 * Sets the flow status to DISPOSE, which signals that resources should be released.
	 */
	default void setDisposeStatus() {
		setFlowStatus(FlowStatus.DISPOSE);
	}

	/**
	 * Checks if this scope is closed and no longer usable.
	 *
	 * @return true if the scope is closed, false otherwise
	 */
	boolean isClosed();

	/**
	 * Returns a piece of data associated with this scope by key. The default implementation returns null.
	 *
	 * @param key
	 *            The key for the data
	 * @return The data associated with the key, or null if none exists
	 */
	default Object getData(final String key) {
		return null;
	}

	/**
	 * Associates a piece of data with this scope by key. The default implementation does nothing.
	 *
	 * @param key
	 *            The key for the data
	 * @param value
	 *            The data to associate with the key
	 */
	default void setData(final String key, final Object value) {}

	/**
	 * Returns the population factory associated with this scope. The population factory is used to create new agents
	 * and populations.
	 *
	 * @return The population factory
	 */
	IPopulationFactory getPopulationFactory();

	/**
	 * Returns the server configuration associated with this scope. The default implementation delegates to the
	 * experiment scope.
	 *
	 * @return The server configuration
	 */
	IServerConfiguration getServerConfiguration();

	/**
	 * Sets the server configuration associated with this scope. The default implementation delegates to the experiment
	 * scope.
	 *
	 * @param config
	 *            The server configuration to set
	 */
	default void setServerConfiguration(final IServerConfiguration config) {
		IExperimentAgent agent = getExperiment();
		if (agent == null) return;
		agent.getScope().setServerConfiguration(config);
	}

	/**
	 * Returns the types manager associated with this scope. The types manager provides access to GAML types defined in
	 * the model.
	 *
	 * @return The types manager, or the built-in types if no model is available
	 */
	ITypesManager getTypes();

	/**
	 * @param name
	 * @param v
	 */
	void setCurrentAgentOrObjectAttributeValue(String name, Object v);

	/**
	 * @param name
	 * @return
	 */
	Object getCurrentAgentOrObjectAttributeValue(String name);

	/**
	 * @return
	 */
	IObject getCurrentObjectOrAgent();

	/**
	 * Returns the graphics context associated with this scope.
	 *
	 * @return The graphics object used for rendering. Null for normal scopes
	 */
	default IGraphics getGraphics() { return null; }

}
