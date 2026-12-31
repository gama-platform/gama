/*******************************************************************************************************
 *
 * ExecutionScope.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.runtime.scope;

import static gama.api.exceptions.GamaRuntimeException.create;
import static gama.api.runtime.scope.IExecutionResult.FAILED;
import static gama.api.runtime.scope.IExecutionResult.PASSED;
import static gama.api.runtime.scope.IExecutionResult.withValue;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.statements.AbstractStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.GamaType;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.ITypesManager;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.agent.IPopulationFactory;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.IClock;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.simulation.IExperimentController;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.simulation.ITopLevelAgent;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.runtime.GamaExecutorService;
import gama.api.runtime.IExecutable;
import gama.api.runtime.IStepable;
import gama.api.types.list.IList;
import gama.api.types.topology.ITopology;
import gama.api.ui.IGui;
import gama.api.ui.displays.IGraphicsScope;
import gama.api.ui.layers.UserInputEvent;
import gama.api.utils.StringUtils;
import gama.api.utils.benchmark.StopWatch;
import gama.api.utils.random.IRandom;
import gama.api.utils.random.RandomUtils;
import gama.api.utils.server.IServerConfiguration;
import gama.dev.COUNTER;
import gama.dev.DEBUG;

/**
 * Standard implementation of {@link IScope} providing the complete execution context for GAML code.
 *
 * <p>
 * ExecutionScope is the primary scope implementation in GAMA, managing the entire execution environment for statements,
 * expressions, and actions. It maintains multiple context stacks (agents, execution contexts, symbols) and provides
 * access to all runtime services needed during execution.
 * </p>
 *
 * <h2>Core Responsibilities</h2>
 * <ul>
 * <li><b>Context Management:</b> Maintains agent stack, execution context stack, and symbol stack</li>
 * <li><b>Variable Access:</b> Provides unified access to local, agent, and global variables</li>
 * <li><b>Execution Control:</b> Manages statement execution, expression evaluation, and flow control</li>
 * <li><b>Runtime Services:</b> Provides access to GUI, random generators, clock, topology, and other services</li>
 * <li><b>Error Handling:</b> Manages exception reporting, try-mode, and error state</li>
 * <li><b>Lifecycle Management:</b> Handles agent initialization, stepping, and disposal</li>
 * </ul>
 *
 * <h2>Internal Structure</h2>
 *
 * <p>
 * ExecutionScope maintains three key context structures:
 * </p>
 *
 * <pre>
 * ExecutionScope {
 *   - executionContext: IExecutionContext      // Variable scoping and local vars
 *   - agentContext: AgentExecutionContext      // Agent stack
 *   - additionalContext: SpecialContext        // Services and special data
 *   - flowStatus: FlowStatus                   // Execution flow control
 *   - scopeName: String                        // Scope identifier
 * }
 * </pre>
 *
 * <h2>Usage Examples</h2>
 *
 * <h3>Creating a Scope</h3>
 *
 * <pre>{@code
 * // Create scope for an experiment agent
 * ITopLevelAgent experimentAgent = ...;
 * ExecutionScope scope = new ExecutionScope(experimentAgent);
 *
 * // Create scope with a custom name
 * ExecutionScope namedScope = new ExecutionScope(experimentAgent, "MyScope");
 *
 * // Scope is now ready for execution
 * IExecutionResult result = scope.execute(statement, agent, null);
 * }</pre>
 *
 * <h3>Executing Statements</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 * IAgent agent = scope.getSimulation().getAgent("agent_0");
 * IStatement statement = ...; // e.g., a reflex or action
 *
 * // Execute in agent's context
 * IExecutionResult result = scope.execute(statement, agent, null);
 *
 * if (result.passed()) {
 *     Object returnValue = result.getValue();
 *     // Process result...
 * }
 * }</pre>
 *
 * <h3>Managing Agent Context</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 *
 * // Push an agent onto the stack
 * boolean pushed = scope.push(agent);
 * try {
 * 	// Agent is now the current context
 * 	assert scope.getAgent() == agent;
 *
 * 	// Access agent's variables
 * 	Object value = scope.getVarValue("my_attribute");
 *
 * 	// Execute code in agent's context
 * 	scope.execute(statement);
 * } finally {
 * 	// Always pop to restore previous context
 * 	if (pushed) { scope.pop(agent); }
 * }
 * }</pre>
 *
 * <h3>Variable Access</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 * scope.push(agent);
 *
 * // Access agent attributes
 * String name = (String) agent.getAttribute(scope, "name");
 *
 * // Access global variables
 * int worldSize = (Integer) scope.getGlobalVarValue("world_size");
 *
 * // Access local/temporary variables
 * Object localValue = scope.getVarValue("temp_var");
 *
 * // Set variables
 * scope.setVarValue("my_var", 42);
 * agent.setFloat(scope, "energy", 100.0);
 * scope.setGlobalVarValue("total_count", 1000);
 * }</pre>
 *
 * <h3>Flow Control</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 *
 * // Execute loop body
 * for (int i = 0; i < 10; i++) {
 * 	scope.execute(bodyStatement);
 *
 * 	// Check for break
 * 	if (scope.getAndClearBreakStatus() != null) {
 * 		break; // Exit loop
 * 	}
 *
 * 	// Check for continue
 * 	if (scope.getAndClearContinueStatus() != null) {
 * 		continue; // Skip to next iteration
 * 	}
 *
 * 	// Check for return
 * 	if (scope.getAndClearReturnStatus() != null) { return scope.getVarValue("result"); }
 * }
 * }</pre>
 *
 * <h3>Error Handling</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 *
 * // Disable error reporting for experimental code
 * scope.disableErrorReporting();
 * try {
 * 	// Errors won't be reported to user
 * 	riskyOperation(scope);
 * }
 *
 * // Use try-mode for exception handling
 * scope.enableTryMode();
 * try {
 * 	scope.execute(statement);
 * } catch (GamaRuntimeException e) {
 * 	// Handle error
 * 	scope.setCurrentError(e);
 * } finally {
 * 	scope.disableTryMode();
 * }
 * }</pre>
 *
 * <h3>Accessing Runtime Services</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 *
 * // Access random generator
 * IRandom random = scope.getRandom();
 * double randomValue = random.next();
 *
 * // Access GUI
 * IGui gui = scope.getGui();
 * gui.inform("Simulation started");
 *
 * // Access clock
 * IClock clock = scope.getClock();
 * double currentTime = clock.getTime();
 *
 * // Access topology
 * ITopology topology = scope.getTopology();
 * List<IAgent> neighbors = topology.getNeighborsOf(agent, 10.0, scope);
 *
 * // Access types
 * IType intType = scope.getType("int");
 * }</pre>
 *
 * <h3>Copying Scopes</h3>
 *
 * <pre>{@code
 * ExecutionScope originalScope = new ExecutionScope(root);
 *
 * // Create a copy for nested execution
 * IScope copyScope = originalScope.copy("NestedExecution");
 *
 * // Create a graphics scope for display operations
 * IGraphicsScope graphicsScope = originalScope.copyForGraphics("Display");
 * graphicsScope.setGraphics(graphics);
 * }</pre>
 *
 * <h3>Agent Lifecycle</h3>
 *
 * <pre>{@code
 * ExecutionScope scope = new ExecutionScope(root);
 * IAgent newAgent = ...; // Newly created agent
 *
 * // Initialize the agent
 * IExecutionResult initResult = scope.init(newAgent);
 *
 * if (initResult.passed()) {
 *     // Step the agent each cycle
 *     IExecutionResult stepResult = scope.step(newAgent);
 *
 *     if (!stepResult.passed()) {
 *         // Handle step failure
 *     }
 * }
 * }</pre>
 *
 * <h2>Scope Lifecycle</h2>
 *
 * <p>
 * A typical scope lifecycle:
 * </p>
 *
 * <pre>
 * 1. Creation:     new ExecutionScope(root)
 * 2. Usage:        scope.execute(), scope.push(), scope.getVarValue(), etc.
 * 3. Disposal:     scope.clear() or scope.close()
 * 4. After clear:  scope.isClosed() returns true, scope is unusable
 * </pre>
 *
 * <h2>Thread Safety</h2>
 *
 * <p>
 * ExecutionScope is NOT thread-safe: a scope must only be used by one thread at a time. Threads that need to execute
 * code on behalf of an agent use a {@link #copy(String) copy} of its scope; a copy made by another thread than the one
 * executing in the scope does not share anything mutable with it. Parallel executions use {@link #fork(String) forks},
 * which share the local variables of the scope (whose accesses are then synchronized) and its (immutable) agent stack.
 * The flow status is volatile, as it can be changed by other threads to interrupt an execution.
 * </p>
 *
 * <h2>Performance Considerations</h2>
 *
 * <ul>
 * <li><b>Context Stacks:</b> Push/pop operations are optimized but should still be minimized in tight loops</li>
 * <li><b>Variable Access:</b> Local variables are faster to access than agent attributes or global variables</li>
 * <li><b>Benchmarking:</b> Scope implements IBenchmarkable and tracks execution time when benchmarking is enabled</li>
 * </ul>
 *
 * <h2>Integration with GAMA Framework</h2>
 *
 * <p>
 * ExecutionScope is used throughout GAMA:
 * </p>
 * <ul>
 * <li>Agents maintain their own scope for execution</li>
 * <li>Statements receive a scope for execution</li>
 * <li>Expressions evaluate within a scope</li>
 * <li>Actions execute within a caller's scope</li>
 * <li>Displays use GraphicsScope (subclass) for rendering</li>
 * </ul>
 *
 * @see IScope
 * @see GraphicsScope
 * @see ExecutionContext
 * @see AgentExecutionContext
 * @see SpecialContext
 *
 * @author drogoul
 * @since 23 mai 2013
 */
@SuppressWarnings ({ "unchecked", "rawtypes" })
public class ExecutionScope implements IScope {

	/** The Constant ATTRIBUTES. */
	private static final String ATTRIBUTES = "%_attributes_%";

	/**
	 * Placeholder scope name returned when detailed naming is disabled (tracing off). Avoids the costly
	 * StringBuilder/COUNTER/stringValue allocations on every scope construction.
	 */
	private static final String ANONYMOUS_SCOPE_NAME = "<scope>";

	/** Name of the copies of target scopes used to execute statements (see {@link #execute}). */
	private static final String TARGET_SCOPE_NAME = "for the execution in the target scope";

	/** The scope name. */
	private final String scopeName;

	/** The execution context. */
	protected IExecutionContext executionContext;

	/** The pending invocation (call data of the executable about to be executed in this scope). */
	private Invocation invocation;

	/** Frames of the source scope retained by this copy or fork until it is cleared. */
	private ExecutionContext retainedFrames;

	/** Random generator used when the scope has no root agent. Lazily created. */
	private IRandom fallbackRandom;

	/**
	 * Flat Copy-on-Fork agent stack: push/pop are O(1) array writes with zero per-step {@link AgentExecutionContext}
	 * allocation. Forked/copied scopes snapshot the active slice independently.
	 */
	private IObject[] agentStack = new IObject[16];
	private int agentDepth = 0;

	/** Monotonic version incremented on every agent push/pop/clear to validate O(1) cached simulation/owner lookups. */
	private int agentStackVersion = 0;
	private int cachedSimVersion = -1;
	private ISimulationAgent cachedSimulation;
	/** Population-keyed 1-entry cache for {@link #getSimulation()} across sequential agent push/pop batches. */
	private IPopulation<?> cachedSimPop;
	private ISimulationAgent cachedSimByPop;

	/**
	 * Small pool of disposed symbol frames (variable-argument frames pushed for action/primitive calls, statement
	 * sequences and interpreted fallbacks). {@link #pop(gama.api.gaml.symbols.ISymbol)} already disposes the frame
	 * (clearing all locals), so a non-shared disposed frame is unreachable and can be rebound on the next
	 * {@link #push(gama.api.gaml.symbols.ISymbol)} instead of allocating a new {@link ExecutionContext}. This removes
	 * the per-call frame allocation on hot paths such as compiled update expressions calling primitive actions. Frames
	 * that were ever shared with a copy or fork are never pooled.
	 */
	private static final int SYMBOL_FRAME_POOL_SIZE = 4;

	private ExecutionContext[] symbolFramePool;

	/** Agent stack version for which {@link #cachedServiceOwner} is valid. */
	private int cachedServiceOwnerVersion = -1;

	/** Owner of agent-bound services for the cached context. */
	private ITopLevelAgent cachedServiceOwner;

	/** Whether the service owner cache has been initialized, including when its value is null. */
	private boolean serviceOwnerCached;

	/**
	 * Fast 1-entry cache mapping the last stepped agent's population to its top-level service owner (99.9%+ hit rate).
	 */
	private IPopulation<?> cachedServiceOwnerPop;
	private ITopLevelAgent cachedServiceOwnerByPop;

	/** The thread owning this scope (moved from per-frame ExecutionContext to eliminate volatile writes per push). */
	private volatile Thread ownerThread = Thread.currentThread();

	/** The additional context. */
	protected final SpecialContext additionalContext = new SpecialContext();

	/** Whether tracing and the 'try' mode are on. Only changed by the thread executing in the scope. */
	private boolean _trace, _in_try_mode;

	/** Whether errors are not reported. Can be changed by other threads (displays) */
	private volatile boolean _errors_disabled;

	/** The flow status. Volatile, as other threads can change it to interrupt the execution. */
	private volatile FlowStatus flowStatus = FlowStatus.NORMAL;

	/** Atomic access to {@link #flowStatus}. */
	private static final VarHandle FLOW_STATUS;

	static {
		try {
			FLOW_STATUS = MethodHandles.lookup().findVarHandle(ExecutionScope.class, "flowStatus", FlowStatus.class);
		} catch (final ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	/** The current symbol. */
	// private ISymbol currentSymbol;

	/**
	 * Instantiates a new execution scope.
	 *
	 * @param root
	 *            the root
	 */
	public ExecutionScope(final ITopLevelAgent root) {
		this(root, null);
	}

	/**
	 * Instantiates a new execution scope.
	 *
	 * @param root
	 *            the root
	 * @param otherName
	 *            the other name
	 */
	public ExecutionScope(final ITopLevelAgent root, final String otherName) {
		this(root, otherName, null, null, null);
	}

	/**
	 * Instantiates a new execution scope.
	 *
	 * <p>
	 * The expensive scope-name string (which involves a stack walk via {@code COUNTER.COUNT()} and a
	 * {@code stringValue()} call on the root agent) is only built when tracing is enabled (i.e. the {@code _trace} flag
	 * has been set via {@link #setTrace(boolean)}). When tracing is off the scope name is set to the lightweight
	 * constant {@value #ANONYMOUS_SCOPE_NAME} so that the constructor is allocation-free with respect to name
	 * computation.
	 * </p>
	 *
	 * @param root
	 *            the root
	 * @param otherName
	 *            the other name
	 * @param context
	 *            the context
	 * @param agentContext
	 *            the agent context
	 * @param specialContext
	 *            the special context
	 */
	public ExecutionScope(final ITopLevelAgent root, final String otherName, final IExecutionContext context,
			final AgentExecutionContext agentContext, final SpecialContext specialContext) {
		setRoot(root);
		this.scopeName = ANONYMOUS_SCOPE_NAME;
		this.setExecutionContext(
				context == null ? ExecutionContext.create(this, null) : context.createCopy(this, null));
		if (agentContext == null) {
			this.agentStack[0] = root;
			this.agentDepth = 1;
		} else {
			int depth = 0;
			for (AgentExecutionContext c = agentContext; c != null; c = c.getOuterContext()) { depth++; }
			if (depth > this.agentStack.length) { this.agentStack = new IObject[depth]; }
			this.agentDepth = depth;
			int idx = depth - 1;
			for (AgentExecutionContext c = agentContext; c != null; c = c.getOuterContext()) {
				this.agentStack[idx--] = c.getCurrentObjectOrAgent();
			}
		}
		this.additionalContext.copyFrom(specialContext);
	}

	/** How a copy of a scope shares the local variables and agent stack of its source. */
	protected enum Sharing {
		/** Shared only if the current thread is the one executing in the source (see {@link #copy(String)}). */
		IF_OWNED,
		/** Always shared (see {@link #fork(String)}). Only possible if the source is not used by another thread. */
		ALWAYS,
		/** Never shared (see {@link #detachedCopy(String)}). */
		NEVER
	}

	/**
	 * Instantiates a copy of a scope (see {@link #copy(String)}, {@link #fork(String)} and
	 * {@link #detachedCopy(String)}).
	 *
	 * @param source
	 *            the scope to copy
	 * @param otherName
	 *            the other name
	 * @param sharing
	 *            whether the copy shares the local variables and agent stack of the source
	 */
	protected ExecutionScope(final ExecutionScope source, final String otherName, final Sharing sharing) {
		final ITopLevelAgent root = source.getRoot();
		setRoot(root);
		this.scopeName = source._trace ? "Scope #" + COUNTER.COUNT() + " (" + otherName + ")" : ANONYMOUS_SCOPE_NAME;
		final IExecutionContext context = source.executionContext;
		if (context instanceof ExecutionContext ec && (sharing == Sharing.ALWAYS
				|| sharing == Sharing.IF_OWNED && source.ownerThread == Thread.currentThread())) {
			// Enclosing variables remain visible to workers until their joined forks are cleared.
			ec.retain();
			retainedFrames = ec;
			this.executionContext = ExecutionContext.create(this, ec, null);
			// Copy-on-Fork: snapshot the source's agent stack slice so parent and child mutate independently.
			final int d = source.agentDepth;
			if (d > this.agentStack.length) { this.agentStack = new IObject[d]; }
			System.arraycopy(source.agentStack, 0, this.agentStack, 0, d);
			this.agentDepth = d;
		} else {
			// The source can be in use by another thread: nothing mutable is shared with it
			this.executionContext = ExecutionContext.create(this, null);
			this.agentStack[0] = root;
			this.agentDepth = 1;
		}
		this.additionalContext.copyFrom(source.additionalContext);
	}

	/**
	 * Materializes an immutable {@link AgentExecutionContext} chain representing the current agent stack plus
	 * {@code agent} on top (retained for API compatibility; {@link #push(IObject)} uses the flat array stack directly).
	 */
	public AgentExecutionContext createChildContext(final IObject agent) {
		AgentExecutionContext ctx = null;
		for (int i = 0; i < agentDepth; i++) { ctx = new AgentExecutionContext(agentStack[i], ctx); }
		return new AgentExecutionContext(agent, ctx);
	}

	/**
	 * Method clear()
	 *
	 * @see gama.api.runtime.scope.IScope#clear()
	 */
	@Override
	public void clear() {
		if (retainedFrames != null) {
			retainedFrames.release();
			retainedFrames = null;
		}
		if (executionContext != null) { executionContext.dispose(); }
		invocation = null;
		setExecutionContext(null);
		Arrays.fill(agentStack, 0, agentDepth, null);
		agentDepth = 0;
		agentStackVersion++;
		cachedSimVersion = -1;
		cachedSimulation = null;
		cachedSimPop = null;
		cachedSimByPop = null;
		symbolFramePool = null;
		cachedServiceOwnerVersion = -1;
		cachedServiceOwner = null;
		serviceOwnerCached = false;
		cachedServiceOwnerPop = null;
		cachedServiceOwnerByPop = null;
		additionalContext.clear();
		// currentSymbol = null;
		setFlowStatus(FlowStatus.DISPOSE);
	}

	@Override
	public void disableErrorReporting() {
		_errors_disabled = true;
	}

	@Override
	public boolean reportErrors() {
		return !_errors_disabled;
	}

	/**
	 * In 'try' mode, the errors are thrown even if _errors_disabled is true
	 */
	@Override
	public void enableTryMode() {
		_in_try_mode = true;
	}

	@Override
	public void disableTryMode() {
		_in_try_mode = false;
	}

	@Override
	public boolean isInTryMode() { return _in_try_mode; }

	@Override
	public void setTrace(final boolean t) { _trace = t; }

	@Override
	public boolean isTracing() { return _trace; }

	/**
	 *
	 * Method interrupted(). Returns true if the scope is currently marked as interrupted.
	 *
	 * @see gama.api.runtime.scope.IScope#interrupted()
	 */
	@Override
	public final boolean interrupted() {
		// FlowStatus.NORMAL is the only non-interrupting state; avoid EnumSet.contains on every statement check.
		if (flowStatus != FlowStatus.NORMAL) return true;
		// Fast path: skip experiment lookup and interface dispatch when no experiment is cancelling.
		if (!GAMA.hasPendingCancellation()) return false;
		final IExperimentAgent experiment = getExperiment();
		return experiment != null && experiment.isCancellationRequested();
	}

	@Override
	public final boolean isClosed() { return flowStatus == FlowStatus.DISPOSE; }

	// @Override
	// public void setInterrupted() {
	// this._interrupted = true;
	// }

	/**
	 * @return true if the root agent of the scope is marked as interrupted (i.e. dead)
	 */

	// public boolean _root_interrupted() {
	// // return ROOT_INTERRUPTING
	//
	// return /* _interrupted */ flowStatus == FlowStatus.CLOSE /* || getRoot() == null || getRoot().dead(); */;
	// }

	@Override
	public boolean isOnUserHold() {
		final ITopLevelAgent root = getRoot();
		if (root == null) return false;
		return root.isOnUserHold();
	}

	@Override
	public void setOnUserHold(final boolean state) {
		final ITopLevelAgent root = getRoot();
		if (root == null) return;
		root.setOnUserHold(state);
	}

	// @Override
	// public final void interruptAction() {
	// _action_halted = true;
	// }

	/**
	 * Interrupt loop.
	 */
	// @Override
	// public final void interruptLoop() {
	// _loop_halted = true;
	// }
	//
	// @Override
	// public final void interruptAgent() {
	// _agent_halted = true;
	// }

	/**
	 * Pushes an agent or object on the stack of the scope. As a scope is used by one thread at a time, no
	 * synchronization is necessary.
	 *
	 * @param agent
	 *            the agent
	 * @return true, if successful
	 */
	@Override
	public boolean push(final IObject agent) {
		final int depth = agentDepth;
		final IObject obj = depth == 0 ? null : agentStack[depth - 1];
		if (obj == null) {
			// Previous context didnt have a root.
			if (agent instanceof ITopLevelAgent tla) { setRoot(tla); }
			// get rid of the previous context **important**
			if (depth > 0) { Arrays.fill(agentStack, 0, depth, null); }
			agentStack[0] = agent;
			agentDepth = 1;
			agentStackVersion++;
			return true;
		}
		if (obj == agent) return false;
		if (depth == agentStack.length) { agentStack = Arrays.copyOf(agentStack, depth << 1); }
		agentStack[depth] = agent;
		agentDepth = depth + 1;
		agentStackVersion++;
		return true;
	}

	/**
	 * Sets the root.
	 *
	 * @param agent
	 *            the new root
	 */
	protected void setRoot(final ITopLevelAgent agent) {
		additionalContext.rootAgent = agent;
		additionalContext.experiment = agent == null ? null : agent.getExperiment();
	}

	/**
	 * Method pop()
	 *
	 * @see gama.api.runtime.scope.IScope#pop(gama.api.kernel.agent.IAgent)
	 */
	@Override
	public void pop(final IObject agent) {
		if (agentDepth == 0) {
			DEBUG.OUT("Agents stack is empty");
			return;
		}
		agentStack[--agentDepth] = null;
		agentStackVersion++;
		getAndClearDeathStatus();
	}

	/**
	 * Method push()
	 *
	 * @see gama.api.runtime.scope.IScope#push(gama.gaml.statements.IStatement)
	 */
	@Override
	public void push(final ISymbol statement) {
		setCurrentSymbol(statement);
		final ExecutionContext pooled = pollSymbolFrame();
		if (pooled != null) {
			// Mirrors ExecutionContext.create(outer, command): the frame's scope follows its outer context.
			pooled.rebind(executionContext == null ? this : executionContext.getScope(), executionContext, statement);
			setExecutionContext(pooled);
			return;
		}
		if (executionContext != null) {
			setExecutionContext(executionContext.createChildContext(statement));
		} else {
			setExecutionContext(ExecutionContext.create(this, statement));
		}
	}

	private ExecutionContext pollSymbolFrame() {
		final ExecutionContext[] pool = symbolFramePool;
		if (pool == null) return null;
		for (int i = 0; i < pool.length; i++) {
			final ExecutionContext frame = pool[i];
			if (frame != null) {
				pool[i] = null;
				return frame;
			}
		}
		return null;
	}

	private boolean offerSymbolFrame(final IExecutionContext frame) {
		// Only never-shared frames: a shared frame may still be read by forked scopes.
		if (frame instanceof ExecutionContext ec && !ec.isShared()) {
			ExecutionContext[] pool = symbolFramePool;
			if (pool == null) { pool = symbolFramePool = new ExecutionContext[SYMBOL_FRAME_POOL_SIZE]; }
			for (int i = 0; i < pool.length; i++) {
				if (pool[i] == null) {
					ec.resetForPool();
					pool[i] = ec;
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public void setCurrentSymbol(final ISymbol statement) {
		if (executionContext != null) { executionContext.setCurrentSymbol(statement); }
		if (statement != null && _trace) { writeTrace(); }
	}

	/**
	 *
	 */
	private void writeTrace() {
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < executionContext.depth(); i++) { sb.append(StringUtils.TAB); }
		sb.append(getCurrentSymbol().getTrace(this));
		this.getGui().getConsole().informConsole(sb.toString(), getRoot());
	}

	/**
	 * Pop loop.
	 */
	// @Override
	// public void popLoop() {
	// // _loop_halted = false;
	// }

	// @Override
	// public void popAction() {
	// _action_halted = false;
	// }

	/**
	 * Method pop()
	 *
	 * @see gama.api.runtime.scope.IScope#pop(gama.gaml.statements.IStatement)
	 */
	@Override
	public void pop(final ISymbol symbol) {
		if (executionContext != null) {
			final IExecutionContext previous = executionContext;
			setExecutionContext(executionContext.getOuterContext());
			if (!offerSymbolFrame(previous)) { previous.dispose(); }
		}
	}

	@Override
	public ISymbol getCurrentSymbol() { return executionContext == null ? null : executionContext.getCurrentSymbol(); }

	/**
	 * Method execute(). Asks the scope to manage the execution of a statement on an agent, taking care of pushing the
	 * agent on the stack, verifying the runtime state, etc. This method accepts optional arguments (which can be null)
	 *
	 * @see gama.api.runtime.scope.IScope#execute(gama.gaml.statements.IStatement, gama.api.kernel.agent.IAgent)
	 */
	@Override
	public IExecutionResult execute(final IExecutable statement, final IObject target,
			final boolean useTargetScopeForExecution, final Arguments args) {
		final Object raw = executeRaw(statement, target, useTargetScopeForExecution, args);
		return raw == EXECUTION_FAILED ? FAILED : withValue(raw);
	}

	@Override
	public Object executeValue(final IExecutable statement, final IObject target,
			final boolean useTargetScopeForExecution, final Arguments args) {
		final Object raw = executeRaw(statement, target, useTargetScopeForExecution, args);
		return raw == EXECUTION_FAILED ? Boolean.FALSE : raw;
	}

	@Override
	public boolean executePassed(final IExecutable statement, final IObject target, final Arguments args) {
		return executeRaw(statement, target, false, args) != EXECUTION_FAILED;
	}

	/**
	 * Core execution path returning the raw statement value or {@link #EXECUTION_FAILED}, avoiding
	 * {@link IExecutionResult} allocations for callers that only need the value or pass/fail status.
	 */
	private Object executeRaw(final IExecutable statement, final IObject target,
			final boolean useTargetScopeForExecution, final Arguments args) {
		if (statement == null || !canContinue(target)) return EXECUTION_FAILED;
		if (useTargetScopeForExecution && target instanceof IAgent a) {
			final IScope targetScope = a.getScope();
			if (targetScope != null && targetScope != this) {
				final IScope copy = targetScope.copy(TARGET_SCOPE_NAME);
				try {
					copy.setData(UserInputEvent.SCOPE_KEY, getData(UserInputEvent.SCOPE_KEY));
					return copy instanceof ExecutionScope es ? es.executeRaw(statement, target, false, args)
							: copy.executeValue(statement, target, false, args);
				} finally {
					copy.clear();
				}
			}
		}
		final boolean isRemote = statement instanceof IStatement.Remote;
		final boolean isWithArgs = !isRemote && statement instanceof IStatement.WithArgs;
		final boolean needsInvocation = isRemote || isWithArgs;
		final IObject caller =
				needsInvocation || !(statement instanceof AbstractStatement) ? this.getCurrentObjectOrAgent() : null;
		final IAgent agent = isRemote || !(statement instanceof AbstractStatement) ? this.getAgent() : null;
		final boolean pushed = push(target);
		Invocation previous = null;
		boolean invoked = false;
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, statement) : null;
		try {
			if (needsInvocation) {
				final IAgent myself;
				if (isRemote && ((IStatement.Remote) statement).isCreate() && target.equals(caller)
						&& this.agentDepth > 1) {
					// #3407: when creating a micro-experiment where caller == target, myself is the outer agent.
					myself = firstAgentFrom(this.agentDepth - 2);
				} else {
					myself = agent;
				}
				previous = setInvocation(new Invocation(statement, args, args == null ? null : caller, myself));
				invoked = true;
			} else if (!(statement instanceof AbstractStatement)) {
				// Legacy protocol only for non-AbstractStatement executables
				statement.setRuntimeArgs(this, args);
				statement.setMyself(agent);
			}
			return statement.executeOn(this);
		} catch (final Exception g) {
			GAMA.reportAndThrowIfNeeded(this, g instanceof GamaRuntimeException e ? e : create(g, this), true);
			return EXECUTION_FAILED;
		} finally {
			if (w != null) { w.close(); }
			if (invoked) { setInvocation(previous); }
			if (pushed) { pop(target); }
		}
	}

	@Override
	public Invocation setInvocation(final Invocation invocation) {
		final Invocation previous = this.invocation;
		this.invocation = invocation;
		return previous;
	}

	@Override
	public Object executeInCurrentContext(final IStatement statement) {
		if (statement == null) return EXECUTION_FAILED;
		final IObject target = getCurrentObjectOrAgent();
		if (!canContinue(target)) return EXECUTION_FAILED;
		final boolean isRemote = statement instanceof IStatement.Remote;
		final boolean hasInvocation = isRemote || statement instanceof IStatement.WithArgs;
		Invocation previous = null;
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, statement) : null;
		try {
			if (hasInvocation) {
				final IAgent myself;
				if (isRemote && ((IStatement.Remote) statement).isCreate() && this.agentDepth > 1) {
					myself = firstAgentFrom(this.agentDepth - 2);
				} else {
					myself = target instanceof IAgent a ? a : getAgent();
				}
				previous = setInvocation(new Invocation(statement, null, null, myself));
			} else if (!(statement instanceof AbstractStatement)) {
				statement.setRuntimeArgs(this, null);
				statement.setMyself(target instanceof IAgent a ? a : getAgent());
			}
			return statement.executeOn(this);
		} catch (final Exception g) {
			GAMA.reportAndThrowIfNeeded(this, g instanceof GamaRuntimeException e ? e : create(g, this), true);
			return EXECUTION_FAILED;
		} finally {
			if (w != null) { w.close(); }
			if (hasInvocation) { setInvocation(previous); }
		}
	}

	@Override
	public void resetLoopContext(final ISymbol loopSymbol, final String varName, final Object value) {
		// Reuse unshared loop frames in place; shared frames retained by a fork/copy must be replaced to keep snapshots
		// intact.
		if (executionContext instanceof ExecutionContext ec && !ec.isShared()) {
			ec.resetForLoop(varName, value);
		} else {
			pop(loopSymbol);
			push(loopSymbol);
			if (varName != null) { setVarValue(varName, value, true); }
		}
	}

	@Override
	public boolean executeDraw(final IStatement.Draw statement) {
		if (!canContinue(getCurrentObjectOrAgent())) return false;
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, statement) : null;
		try {
			if (!(statement instanceof AbstractStatement)) {
				statement.setRuntimeArgs(this, null);
				statement.setMyself(getAgent());
			}
			statement.executeOn(this);
			return true;
		} catch (final Exception e) {
			GAMA.reportAndThrowIfNeeded(this, e instanceof GamaRuntimeException g ? g : create(e, this), true);
			return false;
		} finally {
			if (w != null) { w.close(); }
		}
	}

	@Override
	public Invocation takeInvocation(final IExecutable executable) {
		final Invocation result = invocation;
		if (result == null || result.executable() != executable) return null;
		invocation = null;
		return result;
	}

	@Override
	public void stackArguments(final Arguments actualArgs, final IObject caller) {
		if (actualArgs == null) return;
		if (actualArgs.hasEvaluatedValues()) {
			// Values were already evaluated in the caller's scope by evaluateAgainst(), so no caller push is needed.
			final int count = actualArgs.getEvaluatedCount();
			final String[] keys = actualArgs.getEvaluatedKeys();
			final Object[] vals = actualArgs.getEvaluatedValues();
			for (int i = 0; i < count; i++) { addVarWithValue(keys[i], vals[i]); }
			return;
		}
		if (actualArgs.isEmpty()) return;
		boolean callerPushed = false;
		if (caller != null) { callerPushed = push(caller); }
		try {
			actualArgs.forEachArgument((a, b) -> {
				final IExpression<?> e = b.getExpression();
				if (e != null) { addVarWithValue(a, e.value(ExecutionScope.this)); }
				return true;
			});

		} finally {
			if (callerPushed) { pop(caller); }
		}
	}

	@Override
	public IExecutionResult step(final IStepable agent) {
		if (agent == null || interrupted()) return FAILED;
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return withValue(agent.step(this));
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return FAILED;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (w != null) { w.close(); }
		}
	}

	@Override
	public IExecutionResult init(final IStepable agent) {
		if (agent == null || interrupted()) return FAILED;
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return withValue(agent.init(this));
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return FAILED;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (w != null) { w.close(); }
		}
	}

	@Override
	public IExecutionResult step(final IAgent agent) {
		if (!canContinue(agent)) return FAILED;
		final boolean pushed = push(agent);
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return withValue(agent.step(this));
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return FAILED;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (w != null) { w.close(); }
			if (pushed) { pop(agent); }
		}
	}

	@Override
	public IExecutionResult init(final IAgent agent) {
		if (!canContinue(agent)) return FAILED;
		final boolean pushed = push(agent);
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return withValue(agent.init(this));
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return FAILED;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (w != null) { w.close(); }
			if (pushed) { pop(agent); }
		}
	}

	@Override
	public IExecutionResult evaluate(final IExpression<?> expr, final IObject agent) throws GamaRuntimeException {
		if (!canContinue(agent)) return FAILED;
		final boolean pushed = push(agent);
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return withValue(expr.value(this));
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return FAILED;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (w != null) { w.close(); }
			if (pushed) { pop(agent); }
		}
	}

	@Override
	public <T> T evaluateValue(final IExpression<T> expr, final IObject agent) throws GamaRuntimeException {
		if (!canContinue(agent)) return null;
		final boolean pushed = push(agent);
		final StopWatch w = GAMA.isBenchmarking() ? GAMA.benchmark(this, agent) : null;
		try {
			return expr.value(this);
		} catch (final Throwable ex) {
			if (ex instanceof OutOfMemoryError) {
				GamaExecutorService.EXCEPTION_HANDLER.uncaughtException(Thread.currentThread(), ex);
				return null;
			}
			final GamaRuntimeException g = GamaRuntimeException.create(ex, this);
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return null;
		} finally {
			if (w != null) { w.close(); }
			if (pushed) { pop(agent); }
		}
	}

	/**
	 * Method getVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#getVarValue(java.lang.String)
	 */
	@Override
	public Object getVarValue(final String varName) {
		if (executionContext != null) return executionContext.getTempVar(varName);
		return null;
	}

	/**
	 * Method setVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#setVarValue(java.lang.String, java.lang.Object)
	 */
	@Override
	public void setVarValue(final String varName, final Object val) {
		if (executionContext != null) { executionContext.setTempVar(varName, val); }
	}

	/**
	 * Method setVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#setVarValue(java.lang.String, java.lang.Object)
	 */
	@Override
	public void setVarValue(final String varName, final Object val, final boolean localScopeOnly) {
		if (executionContext != null) {
			if (localScopeOnly) {
				executionContext.putLocalVar(varName, val);
			} else {
				executionContext.setTempVar(varName, val);
			}
		}
	}

	/**
	 * Method saveAllVarValuesIn()
	 *
	 * @see gama.api.runtime.scope.IScope#saveAllVarValuesIn(java.util.Map)
	 */
	@Override
	public void saveAllVarValuesIn(final Map<String, Object> varsToSave) {
		if (executionContext != null && varsToSave != null) { varsToSave.putAll(executionContext.getLocalVars()); }
	}

	/**
	 * Method addVarWithValue()
	 *
	 * @see gama.api.runtime.scope.IScope#addVarWithValue(java.lang.String, java.lang.Object)
	 */
	@Override
	public void addVarWithValue(final String varName, final Object val) {
		if (executionContext != null) { executionContext.putLocalVar(varName, val); }
	}

	/**
	 * Method setEach()
	 *
	 * @see gama.api.runtime.scope.IScope#setEach(java.lang.Object)
	 */
	@Override
	public void setEach(final String name, final Object value) {
		additionalContext.setEach(name, value);
	}

	/**
	 * Method getEach()
	 *
	 * @see gama.api.runtime.scope.IScope#getEach()
	 */
	@Override
	public Object getEach(final String name) {
		return additionalContext.getEach(name);
	}

	/**
	 * Argument getters: see the contract documented in {@link IScope} (missing argument: the default or null; supplied
	 * argument: converted, exceptions propagated).
	 *
	 * @see gama.api.runtime.scope.IScope#getArg(java.lang.String)
	 */
	// @Override
	// public Object getArg(final String name) {
	// return hasArg(name) ? executionContext.getLocalVar(name) : null;
	// }

	// @Override
	// public <T> T getArg(final String name, final IType<T> type) throws GamaRuntimeException {
	// // A missing argument is null; a supplied one (even nil) goes through the GAML conversion of the type.
	// if (!hasArg(name)) return null;
	// return type.cast(this, executionContext.getLocalVar(name), null, false);
	// }

	// @Override
	// @SuppressWarnings ("unchecked")
	// public <T> T getArg(final String name, final T def) throws GamaRuntimeException {
	// if (!hasArg(name)) return def;
	// // The default value also gives the GAML type to convert to; a null default leaves the value unconverted
	// return (T) GamaType.of(def).cast(this, executionContext.getLocalVar(name), null, false);
	// }
	//
	// @Override
	// public final Integer getIntArg(final String name) throws GamaRuntimeException {
	// return getArg(name, Types.INT);
	// }
	//
	// @Override
	// public final Integer getIntArg(final String name, final Integer def) throws GamaRuntimeException {
	// return hasArg(name) ? getArg(name, Types.INT) : def;
	// }
	//
	// @Override
	// public final Double getFloatArg(final String name) throws GamaRuntimeException {
	// return getArg(name, Types.FLOAT);
	// }
	//
	// @Override
	// public final Double getFloatArg(final String name, final Double def) throws GamaRuntimeException {
	// return hasArg(name) ? getArg(name, Types.FLOAT) : def;
	// }
	//
	// @Override
	// public final IList getListArg(final String name) throws GamaRuntimeException {
	// return (IList) getArg(name, Types.LIST);
	// }
	//
	// @Override
	// public final Boolean getBoolArg(final String name) throws GamaRuntimeException {
	// return getArg(name, Types.BOOL);
	// }
	//
	// @Override
	// public final Boolean getBoolArg(final String name, final Boolean def) throws GamaRuntimeException {
	// return hasArg(name) ? getArg(name, Types.BOOL) : def;
	// }
	//
	// @Override
	// public final String getStringArg(final String name) throws GamaRuntimeException {
	// return getArg(name, Types.STRING);
	// }
	//
	// @Override
	// public final String getStringArg(final String name, final String def) throws GamaRuntimeException {
	// return hasArg(name) ? getArg(name, Types.STRING) : def;
	// }

	/**
	 * Method hasArg()
	 *
	 * @see gama.api.runtime.scope.IScope#hasArg(java.lang.String)
	 */
	// @Override
	// public boolean hasArg(final String name) {
	// if (executionContext != null) return executionContext.hasLocalVar(name);
	// return false;
	// }

	/**
	 * Method getAgentVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#getAgentVarValue(gama.api.kernel.agent.IAgent, java.lang.String)
	 */
	// @Override
	// @Deprecated
	// public Object getAgentVarValue(final IObject object, final String name) throws GamaRuntimeException {
	// if (!canContinue(object)) return null;
	// final boolean pushed = push(object);
	// try {
	// return this.getCurrentAgentOrObjectAttributeValue(name);
	// } finally {
	// if (pushed) { pop(object); }
	// }
	// }

	/**
	 * Method setAgentVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#setAgentVarValue(gama.api.kernel.agent.IAgent, java.lang.String,
	 *      java.lang.Object)
	 */
	// @Override
	// @Deprecated
	// public void setAgentVarValue(final IObject object, final String name, final Object v) {
	// if (!canContinue(object)) return;
	// final boolean pushed = push(object);
	// try {
	// this.setCurrentAgentOrObjectAttributeValue(name, v);
	// } finally {
	// if (pushed) { pop(object); }
	// }
	// }
	//
	// @Override
	// @Deprecated
	// public void setAgentVariableValue(final IObject object, final IVariable variable, final Object value) {
	// if (!canContinue(object)) return;
	// final boolean pushed = push(object);
	// try {
	// variable.setVal(this, object, value);
	// } finally {
	// if (pushed) { pop(object); }
	// }
	// }

	/**
	 * Can continue.
	 *
	 * @param object
	 *            the object
	 * @return true, if successful
	 */
	private boolean canContinue(final IObject object) {
		return object != null && (!(object instanceof IAgent agent) || !agent.dead()) && !interrupted();
	}

	@Override
	public IExecutionResult update(final IAgent agent) {
		if (!canContinue(agent)) return FAILED;
		final boolean pushed = push(agent);
		try {
			agent.getPopulation().updateVariables(this, agent);
			return PASSED;
		} catch (final GamaRuntimeException g) {
			GAMA.reportAndThrowIfNeeded(this, g, true);
			return FAILED;
		} finally {
			if (pushed) { pop(agent); }
		}
	}

	/**
	 * Method getGlobalVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#getGlobalVarValue(java.lang.String)
	 */
	@Override
	public Object getGlobalVarValue(final String name) throws GamaRuntimeException {
		// Walk ownership directly to avoid the duplicate hasVar/getVar lookup split across findAttributeOwner and
		// getDirectVarValue.
		IObject current = getCurrentObjectOrAgent();
		if (current == null) { current = getRoot(); }
		while (current != null) {
			final IVariable var = current.getSpecies().getVar(name);
			if (var != null) return var.value(this, current);
			if (current instanceof ITopLevelAgent) { break; }
			if (current instanceof IAgent agent) {
				current = agent.getHost();
			} else {
				final ISimulationAgent owner = current.getModelOwner();
				current = owner == null || owner.dead() ? null : owner;
			}
		}
		throw GamaRuntimeException.error("No accessible global variable named " + name, this);
	}

	/**
	 * Method setGlobalVarValue()
	 *
	 * @see gama.api.runtime.scope.IScope#setGlobalVarValue(java.lang.String, java.lang.Object)
	 */
	@Override
	public void setGlobalVarValue(final String name, final Object v) throws GamaRuntimeException {
		// Walk ownership directly to avoid the duplicate hasVar/getVar lookup split across findAttributeOwner and
		// setDirectVarValue.
		IObject current = getCurrentObjectOrAgent();
		if (current == null) { current = getRoot(); }
		while (current != null) {
			final IVariable var = current.getSpecies().getVar(name);
			if (var != null) {
				var.setVal(this, current, v);
				return;
			}
			if (current instanceof ITopLevelAgent) { break; }
			if (current instanceof IAgent agent) {
				current = agent.getHost();
			} else {
				final ISimulationAgent owner = current.getModelOwner();
				current = owner == null || owner.dead() ? null : owner;
			}
		}
		throw GamaRuntimeException.error("No accessible global variable named " + name, this);
	}

	/**
	 * Follows ownership, not the call stack: an outer caller is not a host of the current target. Simulation and
	 * experiment boundaries prevent imported models from falling back to their controller's attributes.
	 */
	private IObject findAttributeOwner(final String name) {
		IObject current = getCurrentObjectOrAgent();
		if (current == null) { current = getRoot(); }
		while (current != null) {
			if (current.getSpecies().hasVar(name)) return current;
			if (current instanceof ITopLevelAgent) return null;
			if (current instanceof IAgent agent) {
				current = agent.getHost();
			} else {
				final ISimulationAgent owner = current.getModelOwner();
				current = owner == null || owner.dead() ? null : owner;
			}
		}
		return null;
	}

	/**
	 * Method getName()
	 *
	 * @see gama.api.runtime.scope.IScope#getName()
	 */

	@Override
	public String getName() { return scopeName; }

	@Override
	public String toString() {
		return getName();
	}

	/**
	 * Method getTopology()
	 *
	 * @see gama.api.runtime.scope.IScope#getTopology()
	 */
	@Override
	public ITopology getTopology() {
		final ITopology topology = additionalContext.topology;
		if (topology != null) return topology;
		final IAgent a = getAgent();
		return a == null ? null : a.getTopology();
	}

	/**
	 * Method setTopology()
	 *
	 * @see gama.api.runtime.scope.IScope#setTopology(gama.api.types.topology.ITopology)
	 */
	@Override
	public ITopology setTopology(final ITopology topo) {
		// the topology previously forced, not the one of the current agent: restoring the latter would pin it in
		// this scope, and the agents executed afterwards (in an 'ask', for instance) would not use their own
		final ITopology previous = additionalContext.topology;
		additionalContext.topology = topo;
		return previous;
	}

	private IAgent firstAgentFrom(final int topIndex) {
		for (int i = topIndex; i >= 0; i--) {
			if (agentStack[i] instanceof IAgent a) return a;
		}
		return null;
	}

	/**
	 * Method getAgentScope()
	 *
	 * @see gama.api.runtime.scope.IScope#getAgent()
	 */
	@Override
	public IAgent getAgent() {
		if (agentDepth == 0) return null;
		final IObject top = agentStack[agentDepth - 1];
		if (top instanceof IAgent a) return a;
		return firstAgentFrom(agentDepth - 2);
	}

	/**
	 * Gets the current object or agent.
	 *
	 * @return the current object or agent
	 */
	@Override
	public IObject getCurrentObjectOrAgent() {
		return agentDepth == 0 ? null : agentStack[agentDepth - 1];
	}

	/**
	 * Method getSimulationScope()
	 *
	 * @see gama.api.runtime.scope.IScope#getSimulation()
	 */
	@Override
	public ISimulationAgent getSimulation() {
		if (agentDepth > 0) {
			final int v = agentStackVersion;
			if (v == cachedSimVersion) return cachedSimulation;
			final IObject top = agentStack[agentDepth - 1];
			final ISimulationAgent sim;
			if (top instanceof ISimulationAgent s) {
				sim = s;
			} else if (top instanceof IAgent a) {
				// All agents in a population share the same simulation; avoid walking pop -> host -> simulation
				// on every agent push/pop inside RemoteSequence.executeBatch and parallel steppers.
				final IPopulation<?> pop = a.getPopulation();
				if (pop != null && pop == cachedSimPop) {
					sim = cachedSimByPop;
				} else {
					sim = a.getSimulation();
					if (pop != null) {
						cachedSimPop = pop;
						cachedSimByPop = sim;
					}
				}
			} else {
				final IAgent first = firstAgentFrom(agentDepth - 2);
				sim = first == null ? null : first.getSimulation();
			}
			cachedSimVersion = v;
			cachedSimulation = sim;
			return sim;
		}
		final ITopLevelAgent root = getRoot();
		if (root == null) return null;
		return root.getSimulation();
	}

	@Override
	public IExperimentAgent getExperiment() {
		// Cached on SpecialContext (invalidated in setRoot) to avoid walking the host chain on every interrupted()
		// check.
		IExperimentAgent exp = additionalContext.experiment;
		if (exp != null) return exp;
		final ITopLevelAgent root = getRoot();
		if (root == null) return null;
		exp = root.getExperiment();
		if (exp != null) { additionalContext.experiment = exp; }
		return exp;
	}

	@Override
	public IPopulationFactory getPopulationFactory() {
		IExperimentAgent exp = getExperiment();
		if (exp == null) return null;
		return exp.getPopulationFactory();
	}

	/**
	 * Method getModel()
	 *
	 * @see gama.api.runtime.scope.IScope#getModel()
	 */
	@Override
	public IModelSpecies getModel() {
		final ITopLevelAgent root = getRoot();
		if (root == null) return null;
		return root.getModel();
	}

	@Override
	public IType getType(final String name) {
		if (additionalContext.types == null) {
			final IModelSpecies model = getModel();
			// Without a model (e.g. scopes not attached to an experiment), only built-in types are available
			if (model == null || model.getDescription() == null) return Types.get(name);
			additionalContext.types = model.getDescription().getTypesManager();
		}
		return additionalContext.types.get(name);
	}

	/**
	 * Method getClock()
	 *
	 * @see gama.api.runtime.scope.IScope#getClock()
	 */
	@Override
	public IClock getClock() {
		final ITopLevelAgent owner = getCurrentServiceOwner();
		return owner == null ? null : owner.getClock();
	}

	@Override
	public IAgent[] getAgentsStack() {
		if (agentDepth == 0) return new IAgent[0];
		// Stacks are short: a linear de-duplication preserving top-to-bottom order is cheaper than a set
		IAgent[] agents = new IAgent[8];
		int size = 0;
		outer: for (int idx = agentDepth - 1; idx >= 0; idx--) {
			final IAgent agent = firstAgentFrom(idx);
			for (int i = 0; i < size; i++) { if (agents[i] == agent) { continue outer; } }
			if (size == agents.length) { agents = Arrays.copyOf(agents, size * 2); }
			agents[size++] = agent;
		}
		return Arrays.copyOf(agents, size);
	}

	/**
	 * Method pushReadAttributes()
	 *
	 * @see gama.api.runtime.scope.IScope#pushReadAttributes(java.util.Map)
	 */
	@Override
	public void pushReadAttributes(final Map values) {
		addVarWithValue(ATTRIBUTES, values);
	}

	/**
	 * Method popReadAttributes()
	 *
	 * @see gama.api.runtime.scope.IScope#popReadAttributes()
	 */
	@Override
	public Map popReadAttributes() {
		if (executionContext != null) {
			final Map value = (Map) this.getVarValue(ATTRIBUTES);
			executionContext.removeLocalVar(ATTRIBUTES);
			return value;
		}
		return Collections.EMPTY_MAP;
	}

	@Override
	public Map peekReadAttributes() {
		return (Map) this.getVarValue(ATTRIBUTES);
	}

	@Override
	public IGui getGui() {
		if (additionalContext.gui != null) return additionalContext.gui;
		final IExperimentAgent experiment = getExperiment();
		if (experiment == null) {
			additionalContext.gui = GAMA.getGui();
		} else if (experiment.getSpecies().isHeadless()) {
			additionalContext.gui = GAMA.getHeadlessGui();
		} else {
			additionalContext.gui = GAMA.getRegularGui();
		}
		return additionalContext.gui;
	}

	@Override
	public ITopLevelAgent getRoot() { return additionalContext.rootAgent; }

	@Override
	public boolean isPaused() {
		final IExperimentAgent exp = getExperiment();
		if (exp != null) {
			final IExperimentSpecies plan = exp.getSpecies();
			if (plan != null) {
				final IExperimentController controller = plan.getController();
				if (controller != null) return controller.isPaused() || isOnUserHold();
			}
		}
		return isOnUserHold();
	}

	/**
	 * Method getRandom()
	 *
	 * @see gama.api.runtime.scope.IScope#getRandom()
	 */
	@Override
	public IRandom getRandom() {
		final ITopLevelAgent owner = getCurrentServiceOwner();
		if (owner != null) return owner.getRandomGenerator();
		if (fallbackRandom == null) { fallbackRandom = new RandomUtils(); }
		return fallbackRandom;
	}

	private ITopLevelAgent getCurrentServiceOwner() {
		final int v = agentStackVersion;
		if (serviceOwnerCached && cachedServiceOwnerVersion == v) return cachedServiceOwner;
		// Population-keyed 1-entry cache: all agents stepped sequentially in a population share the same top-level
		// host.
		final int topIdx = agentDepth - 1;
		if (topIdx >= 0 && agentStack[topIdx] instanceof IAgent topAgent) {
			final IPopulation<?> pop = topAgent.getPopulation();
			if (pop != null && pop == cachedServiceOwnerPop) {
				cachedServiceOwnerVersion = v;
				cachedServiceOwner = cachedServiceOwnerByPop;
				serviceOwnerCached = true;
				return cachedServiceOwnerByPop;
			}
		}

		ITopLevelAgent owner = null;
		for (int i = topIdx; i >= 0 && owner == null; i--) {
			final IObject current = agentStack[i];
			if (current instanceof ITopLevelAgent topLevelAgent) {
				owner = topLevelAgent;
			} else if (current instanceof IAgent agent) {
				owner = agent.getTopLevelHost();
				if (owner != null && i == topIdx) {
					final IPopulation<?> pop = agent.getPopulation();
					if (pop != null) {
						cachedServiceOwnerPop = pop;
						cachedServiceOwnerByPop = owner;
					}
				}
			} else if (current != null) { owner = current.getModelOwner(); }
		}
		if (owner == null) { owner = getRoot(); }

		cachedServiceOwnerVersion = v;
		cachedServiceOwner = owner;
		serviceOwnerCached = true;
		return owner;
	}

	/**
	 * Copies this scope. If the current thread is the one executing in this scope, the copy shares its local variables
	 * and agent stack (as a {@link #fork(String)} does). Otherwise, as this scope can be in use, the copy only shares
	 * its root and additional context (topology, gui...), and its agent stack only contains the root.
	 */
	@Override
	public IScope copy(final String additionalName) {
		return new ExecutionScope(this, additionalName, Sharing.IF_OWNED);
	}

	@Override
	public IScope fork(final String additionalName) {
		return new ExecutionScope(this, additionalName, Sharing.ALWAYS);
	}

	@Override
	public IScope detachedCopy(final String additionalName) {
		return new ExecutionScope(this, additionalName, Sharing.NEVER);
	}

	@Override
	public void bindToCurrentThread() {
		// Only an idle scope (i.e. at its root frame) can change of thread
		if (executionContext instanceof ExecutionContext ec && ec.getOuterContext() == null) {
			ownerThread = Thread.currentThread();
		}
	}

	/**
	 * Copy as graphics. Graphics scopes are long-lived (displays, layers, caches) and used by other threads than the
	 * one executing in this scope: like {@link #detachedCopy(String)}, they never share its frames.
	 *
	 * @param additionalName
	 *            the additional name
	 * @return the i graphics scope
	 */
	@Override
	public IGraphicsScope copyForGraphics(final String additionalName) {
		return new GraphicsScope(this, additionalName, Sharing.NEVER);
	}

	@Override
	public IExecutionContext getExecutionContext() { return executionContext; }

	@Override
	public void setCurrentError(final GamaRuntimeException g) { additionalContext.currentError = g; }

	@Override
	public GamaRuntimeException getCurrentError() { return additionalContext.currentError; }

	@Override
	public void setFlowStatus(final FlowStatus status) { flowStatus = status; }

	/**
	 * Gets the and clear flow status.
	 *
	 * @return the and clear flow status
	 */
	@Override
	public FlowStatus getAndClearFlowStatus(final FlowStatus comparison) {
		final FlowStatus current = flowStatus;
		// Only clears the expected status: a status set meanwhile by another thread (e.g. DISPOSE) is preserved
		if (current == comparison) { FLOW_STATUS.compareAndSet(this, comparison, FlowStatus.NORMAL); }
		return current;
	}

	/**
	 * Gets the data.
	 *
	 * @param key
	 *            the key
	 * @return the data
	 */
	@Override
	public Object getData(final String key) {
		return additionalContext.getData(key);
	}

	/**
	 * Sets the data.
	 *
	 * @param key
	 *            the key
	 * @param value
	 *            the value
	 */
	@Override
	public void setData(final String key, final Object value) {
		additionalContext.setData(key, value);
	}

	/**
	 * Sets the execution context.
	 *
	 * @param executionContext
	 *            the new execution context
	 */
	@Override
	public void setExecutionContext(final IExecutionContext executionContext) {
		this.executionContext = executionContext;
	}

	@Override
	public IServerConfiguration getServerConfiguration() {
		IExperimentAgent agent = getExperiment();
		if (agent == null) return IServerConfiguration.NULL;
		return agent.getScope().getServerConfiguration();
	}

	@Override
	public ITypesManager getTypes() { return Types.findTypesManager(this); }

	// Unqualified names in GAML fall back to the host of the agent: this is why the deprecated getDirectVarValue is
	// kept
	// here, rather than the scoped getAttribute.
	// @Override
	// @SuppressWarnings ("deprecation")
	// public Object getCurrentAgentOrObjectAttributeValue(final String name) {
	// IObject obj = agentContext == null ? null : agentContext.getCurrentObjectOrAgent();
	// if (obj == null) return null;
	// return obj.getDirectVarValue(this, name);
	// }
	//
	// @Override
	// @SuppressWarnings ("deprecation")
	// public void setCurrentAgentOrObjectAttributeValue(final String name, final Object v) {
	// IObject obj = agentContext == null ? null : agentContext.getCurrentObjectOrAgent();
	// if (obj == null) return;
	// obj.setDirectVarValue(this, name, v);
	// }

}
