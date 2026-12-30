/*******************************************************************************************************
 *
 * IStatement.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.gaml.statements;

import java.util.List;
import java.util.Map;

import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.runtime.IExecutable;
import gama.api.runtime.scope.IScope;
import gama.api.runtime.scope.Invocation;
import gama.api.ui.IExperimentDisplayable;
import gama.api.utils.tests.IndividualTestSummary;
import gama.api.utils.tests.WithTestSummary;

/**
 * Base interface for all GAML statements.
 *
 * <p>
 * A statement represents an executable unit in GAML that can perform actions, modify state, or control execution flow.
 * Statements are the building blocks of agent behaviors, actions, and control structures in GAMA simulations.
 * </p>
 *
 * <h2>Statement Categories</h2>
 *
 * <h3>Control Flow</h3>
 * <ul>
 * <li>{@code if/else} - Conditional execution</li>
 * <li>{@code loop} - Iteration</li>
 * <li>{@code switch/match} - Multi-way branching</li>
 * <li>{@code return} - Exit from actions</li>
 * </ul>
 *
 * <h3>Agent Operations</h3>
 * <ul>
 * <li>{@code create} - Instantiate new agents</li>
 * <li>{@code ask} - Execute code in other agents' context</li>
 * <li>{@code do} - Invoke actions</li>
 * </ul>
 *
 * <h3>Data Operations</h3>
 * <ul>
 * <li>{@code add/remove/put} - Container manipulation</li>
 * <li>{@code save} - Data persistence</li>
 * <li>{@code write} - Console output</li>
 * </ul>
 *
 * <h2>Execution Model</h2>
 * <p>
 * Statements are executed within a scope that provides context including the current agent, global variables, and
 * temporary variables. The execution can return a value and may throw runtime exceptions.
 * </p>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>
 * {@code
 * reflex move {
 *     // Each line is a statement
 *     point target <- any_location_in(world);
 *     do goto(target: target);
 *     if (location = target) {
 *         write "Arrived at destination";
 *     }
 * }
 * }
 * </pre>
 *
 * @author Alexis Drogoul (alexis.drogoul@ird.fr)
 * @since GAMA 1.0
 * @see IExecutable
 * @see ISymbol
 * @see AbstractStatement
 */
public interface IStatement extends ISymbol, IExecutable {

	/**
	 * A sequence executed on a target agent while retaining the caller's lexical variables. The scope supplies
	 * {@code myself} through its invocation; {@code self} denotes the target, including across model boundaries.
	 */
	public interface Remote extends IStatement {

		/** Returns true if this remote sequence belongs to a {@code create} statement (cached by implementations). */
		default boolean isCreate() {
			return getDescription() != null && "create".equals(getDescription().getKeyword());
		}

		/**
		 * Executes this remote sequence sequentially across an array of target agents, reusing a single execution frame
		 * instead of allocating a frame, {@code Invocation}, and {@code IExecutionResult} per target agent.
		 */
		default void executeBatch(final gama.api.runtime.scope.IScope scope,
				final gama.api.types.geometry.IShape[] agents) {
			if (agents == null || agents.length == 0) return;
			executeBatch(scope, agents, 0, agents.length);
		}

		/**
		 * Executes this remote sequence sequentially across the half-open slice {@code agents[begin..end)} without
		 * allocating a frame or {@code Invocation} per agent. Used by both sequential and parallel {@code ask}
		 * execution.
		 */
		default void executeBatch(final gama.api.runtime.scope.IScope scope,
				final gama.api.types.geometry.IShape[] agents, final int begin, final int end) {
			if (agents == null) return;
			for (int i = begin; i < end; i++) {
				scope.executePassed(this, (gama.api.kernel.agent.IAgent) agents[i], null);
				if (scope.getAndClearBreakStatus() == gama.api.runtime.scope.FlowStatus.BREAK) { break; }
			}
		}

	}

	/**
	 * Interface for user-accessible commands in experiments.
	 *
	 * <p>
	 * User commands are actions that can be triggered from the UI, typically appearing as buttons or menu items in
	 * experiment interfaces.
	 * </p>
	 */
	public interface UserCommand extends IStatement.WithArgs, IExperimentDisplayable {

	}

	/** A user-control panel that exposes the commands to display in the UI. */
	public interface UserPanel extends IStatement {

		List<IStatement> getUserCommands();

	}

	/**
	 * Interface for aspect statements that define visual representations.
	 *
	 * <p>
	 * Aspects contain drawing statements that specify how agents should be rendered in displays.
	 * </p>
	 */
	public interface Aspect extends IStatement {

	}

	/**
	 * Interface for action statements that define reusable behaviors.
	 *
	 * <p>
	 * Actions are named sequences of statements that can accept parameters and return values, similar to methods in
	 * object-oriented programming.
	 * </p>
	 */
	public interface Action extends IStatement.WithArgs {

	}

	/**
	 * Interface for statements that accept arguments.
	 *
	 * <p>
	 * This interface is implemented by actions and other parameterized statements. It provides methods for managing
	 * both formal arguments (parameter declarations) and runtime arguments (actual values passed during execution).
	 * </p>
	 */
	public interface WithArgs extends IStatement {

		/**
		 * Sets the formal argument declarations for this statement.
		 *
		 * <p>
		 * Formal arguments define the parameters that this statement accepts, including their names, types, and default
		 * values.
		 * </p>
		 *
		 * @param args
		 *            the formal argument definitions
		 */
		void setFormalArgs(Arguments args);

		/**
		 * Prepares the next execution of this statement in the scope with the runtime argument values.
		 *
		 * <p>
		 * The arguments are not stored in the statement (which is shared by all the simulations and threads executing
		 * it) but handed to it through the scope (see {@link IScope#setInvocation(Invocation)}), so this method must be
		 * followed by the execution of the statement in the same scope. Prefer
		 * {@link IScope#execute(IExecutable, Arguments)}, which does both.
		 * </p>
		 *
		 * @param scope
		 *            the execution scope
		 * @param args
		 *            the runtime argument values
		 */
		@Override
		default void setRuntimeArgs(final IScope scope, final Arguments args) {
			if (scope != null) {
				scope.setInvocation(new Invocation(this, args, args == null ? null : args.getCaller(), null));
			}
		}

	}

	/**
	 * Marker interface for statements that support break/continue.
	 *
	 * <p>
	 * Breakable statements are control structures (like loops) that can be interrupted by {@code break} or
	 * {@code continue} statements.
	 * </p>
	 */
	public interface Breakable extends IStatement {
		// Unused tagging interface (for the moment)
	}

	/**
	 * Interface exposing the target, parallelism expression, and compiled remote sequence of an {@code ask} statement
	 * so {@code gama.api}'s bytecode compiler can emit direct homogeneous population loops.
	 */
	public interface Ask extends IStatement {

		/** Returns the target expression of the {@code ask} statement. */
		IExpression<?> getTarget();

		/** Returns the optional {@code parallel:} facet expression, or {@code null}. */
		IExpression<?> getParallel();

		/** Returns the remote body sequence executed on each target agent. */
		IStatement.Remote getSequence();
	}

	/**
	 * Interface for test statements used in model validation.
	 *
	 * <p>
	 * Test statements allow automated testing of model behavior. They execute assertions and collect results into a
	 * test summary.
	 * </p>
	 */
	public interface Test extends IStatement, WithTestSummary<IndividualTestSummary> {

	}

	/**
	 * Interface for create statements that instantiate agents.
	 *
	 * <p>
	 * Create statements generate new agents and can initialize their attributes using expressions or user-provided
	 * maps.
	 * </p>
	 */
	public interface Create extends IStatement.WithArgs {

		/**
		 * Fills a map with user initialization values for created agents.
		 *
		 * @param scope
		 *            the execution scope
		 * @param map
		 *            the map to fill with initialization data
		 */
		void fillWithUserInit(IScope scope, Map map);

		/**
		 * Gets the header expression that determines how many agents to create.
		 *
		 * @return the header expression
		 */
		IExpression<?> getHeader();

	}

	/**
	 * Marker interface for save statements that persist data.
	 *
	 * <p>
	 * Save statements write data to files in various formats (CSV, shapefile, image, etc.).
	 * </p>
	 */
	public interface Save extends IStatement {

	}

	/**
	 * Marker interface for draw statements used in aspects.
	 *
	 * <p>
	 * Draw statements render graphical elements (shapes, text, images) in displays.
	 * </p>
	 */
	public interface Draw extends IStatement {

	}

	/**
	 * Read-only view of a {@code switch} statement enabling bytecode compilation without depending on
	 * {@code gama.core}.
	 */
	public interface Switch extends IStatement {

		/** Returns the expression evaluated once to match against branches. */
		IExpression<?> getSwitchValue();

		/** Returns the ordered {@code match} / {@code match_one} / {@code match_between} / {@code match_regex} branches. */
		IStatement[] getMatchStatements();

		/** Returns the optional {@code default} branch, or {@code null}. */
		IStatement getDefaultStatement();
	}

	/**
	 * Read-only view of a {@code match} branch inside a {@code switch} statement.
	 */
	public interface Match extends IStatement {

		/** Returns true when {@code switchValue} matches this branch's criterion. */
		boolean matches(IScope scope, Object switchValue) throws gama.api.exceptions.GamaRuntimeException;
	}

	/**
	 * Checks if this statement is empty (contains no executable code).
	 *
	 * <p>
	 * Empty statements can be optimized away or used as placeholders.
	 * </p>
	 *
	 * @return true if the statement is empty, false otherwise
	 */
	default boolean isEmpty() { return true; }

}
