/*******************************************************************************************************
 *
 * GamlBytecodeCompiler.java, in gaml.bytecode.compiler, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gaml.bytecode.compiler;

import static java.lang.constant.ConstantDescs.BSM_CLASS_DATA_AT;
import static java.lang.constant.ConstantDescs.CD_Boolean;
import static java.lang.constant.ConstantDescs.CD_Double;
import static java.lang.constant.ConstantDescs.CD_Integer;
import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_String;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_double;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;
import static java.lang.constant.ConstantDescs.MTD_void;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import gama.annotations.constants.IKeyword;
import gama.api.additions.IGamaGetter;
import gama.api.compilation.IInternalFacets;
import gama.api.compilation.acceleration.ICompiledExpression;
import gama.api.compilation.acceleration.CompiledSequence;
import gama.api.compilation.acceleration.ICompiledSpeciesStep;
import gama.api.compilation.acceleration.ICompiledStatement;
import gama.api.compilation.acceleration.ICompiledWorldStep;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.compilation.descriptions.IDescription;
import gama.api.compilation.descriptions.IModelDescription;
import gama.api.compilation.descriptions.ISpeciesDescription;
import gama.api.compilation.descriptions.IStatementDescription;
import gama.api.compilation.descriptions.ITypeDescription;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.statements.AbstractContainerStatement;
import gama.api.gaml.statements.AbstractStatementSequence;
import gama.api.gaml.statements.ActionStatement;
import gama.api.gaml.statements.ArgStatement;
import gama.api.gaml.statements.IStatement;
import gama.api.gaml.statements.PrimitiveStatement;
import gama.api.gaml.symbols.Arguments;
import gama.api.gaml.symbols.ISymbol;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.IType;
import gama.api.gaml.variables.AttributeDeclaration;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.agent.IPopulation;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.IClass;
import gama.api.kernel.object.IObject;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.kernel.skill.IArchitecture;
import gama.api.kernel.species.IExperimentSpecies;
import gama.api.kernel.species.IModelSpecies;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IGrid;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.runtime.IExecutable;
import gama.api.runtime.IStepable;
import gama.api.runtime.scope.FlowStatus;
import gama.gaml.statements.AddStatement;
import gama.gaml.statements.CreateStatement;
import gama.gaml.statements.PutStatement;
import gama.api.runtime.scope.IExecutionResult;
import gama.api.runtime.scope.IScope;
import gama.api.types.color.IColor;
import gama.api.types.list.IList;
import gama.api.types.map.IMap;
import gama.core.topology.grid.GridVectorKernel;
import gama.dev.DEBUG;
import gaml.bytecode.compiler.BlockAnalyzer.Analysis;
import gaml.bytecode.compiler.BlockAnalyzer.JvmKind;

/**
 * On-demand GAML-to-JVM bytecode compiler built on JDK 25's {@link java.lang.classfile.ClassFile} API and hidden
 * classes ({@link MethodHandles.Lookup#defineHiddenClassWithClassData}).
 *
 * <p>
 * Compiles hot GAML statement sequences ({@code reflex}, {@code action}, {@code init}, {@code abort}, {@code ask}
 * bodies) and standalone expressions ({@code update:}, {@code when:}) into native JVM bytecode with unboxed primitive
 * arithmetic, JVM local variable slots, native loops/branches, and direct typed attribute slot accesses, while falling
 * back seamlessly via {@code condy} class-data constants to existing AST statements and {@link IGamaGetter} helpers for
 * unsupported or extension constructs.
 * </p>
 * <p>
 * Species member bodies, world phases and scheduling expressions are bound to a resolved model. Architecture policy
 * (including weighted choice, BDI deliberation and user interaction) and parallel worker lifecycle remain runtime
 * operations. Generated classes can contain references to statement objects, attribute declarations and bundle-specific
 * method handles. Class bytes alone cannot be persisted and executed in another model or JVM.
 * </p>
 */
public final class GamlBytecodeCompiler {

	static {
		DEBUG.OFF();
	}

	/** Maximum formal parameter count supported for Stage 3 direct action compilation (matches PolyCache 31-bit mask). */
	private static final int MAX_DIRECT_ACTION_ARGS = 31;

	/** Maximum elements in a list/map literal inlined directly into bytecode. */
	static final int MAX_INLINED_LITERAL_ENTRIES = 64;

	/**
	 * Bytecode size threshold above which {@code compileDirectAction} / {@code compileSequence} rebuilds the generated
	 * class using private chunk helper methods so every method stays well below HotSpot's 8,000-byte
	 * {@code HugeMethodLimit} and remains eligible for C2 JIT compilation.
	 */
	private static final int HUGE_METHOD_SPLIT_THRESHOLD = 6500;
	/** Estimated bytecode budget per outlined chunk method. */
	private static final int OUTLINE_TARGET_BYTES = 2600;
	/** Minimum estimated size for outlining a statement group on its own. */
	private static final int OUTLINE_MIN_CHUNK_BYTES = 450;

	/** Supported Stage 4A/5 compiled GAML iterator operator kinds. */
	enum IteratorKind {
		WHERE, COLLECT, COUNT, FIRST_WITH, LAST_WITH, ONE_MATCHES, ALL_MATCH, NONE_MATCHES, SUM_OF, MEAN_OF,
		PRODUCT_OF, WITH_MAX_OF, WITH_MIN_OF, MAX_OF, MIN_OF, SORT_BY
	}

	/** Re-entrancy guard preventing infinite recursion when compiling self/mutually recursive actions. */
	private static final ThreadLocal<Set<ActionStatement>> COMPILING_ACTIONS =
			ThreadLocal.withInitial(HashSet::new);

	/** Compile-time resolved direct GAML-to-GAML action call shared by {@link BlockAnalyzer} and {@link Emitter}. */
	record ResolvedActionCall(ActionStatement action, IClass targetSpecies, IExpression<?>[] matchedArgs,
			String[] formalNames, IType<?>[] formalTypes) {}

	/** Compile-time resolved Stage 5D direct primitive/skill Java action call. */
	record ResolvedPrimitiveCall(PrimitiveStatement prim, IClass targetSpecies, String actionName, String[] argNames,
			IExpression<?>[] argExprs) {}

	private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
	private static final AtomicLong CLASS_COUNTER = new AtomicLong();
	private static final String PKG_INTERNAL = "gaml/bytecode/compiler/";

	// Class descriptors
	private static final ClassDesc CD_COMPILED_STMT = ClassDesc.of(ICompiledStatement.class.getName());
	private static final ClassDesc CD_COMPILED_EXPR = ClassDesc.of(ICompiledExpression.class.getName());
	private static final ClassDesc CD_COMPILED_STEP = ClassDesc.of(ICompiledSpeciesStep.class.getName());
	private static final ClassDesc CD_RUNTIME = ClassDesc.of(BytecodeRuntime.class.getName());
	private static final ClassDesc CD_ISCOPE = ClassDesc.of(IScope.class.getName());
	private static final ClassDesc CD_IOBJECT = ClassDesc.of(IObject.class.getName());
	private static final ClassDesc CD_IAGENT = ClassDesc.of(IAgent.class.getName());
	private static final ClassDesc CD_ISIM_AGENT = ClassDesc.of(ISimulationAgent.class.getName());
	private static final ClassDesc CD_ICLASS = ClassDesc.of(IClass.class.getName());
	private static final ClassDesc CD_ISPECIES = ClassDesc.of(ISpecies.class.getName());
	private static final ClassDesc CD_IVARIABLE = ClassDesc.of(IVariable.class.getName());
	private static final ClassDesc CD_ATTR_DECL = ClassDesc.of(AttributeDeclaration.class.getName());
	private static final ClassDesc CD_IEXPR = ClassDesc.of(IExpression.class.getName());
	private static final ClassDesc CD_IEXPR_ARRAY = CD_IEXPR.arrayType();
	private static final ClassDesc CD_IVAR_EXPR = ClassDesc.of(IVarExpression.class.getName());
	private static final ClassDesc CD_ISTMT = ClassDesc.of(IStatement.class.getName());
	private static final ClassDesc CD_ISTMT_REMOTE = ClassDesc.of(IStatement.Remote.class.getName());
	private static final ClassDesc CD_ISTMT_MATCH = ClassDesc.of(IStatement.Match.class.getName());
	private static final ClassDesc CD_ISTMT_DRAW = ClassDesc.of(IStatement.Draw.class.getName());
	private static final ClassDesc CD_CONTAINER_STMT = ClassDesc.of(AbstractContainerStatement.class.getName());
	private static final ClassDesc CD_PRIM_STMT = ClassDesc.of(PrimitiveStatement.class.getName());
	private static final ClassDesc CD_ISYM = ClassDesc.of(ISymbol.class.getName());
	private static final ClassDesc CD_ITYPE = ClassDesc.of(IType.class.getName());
	private static final ClassDesc CD_IGAMA_GETTER = ClassDesc.of(IGamaGetter.class.getName());
	private static final ClassDesc CD_ISHAPE_ARRAY = ClassDesc.ofDescriptor("[Lgama/api/types/geometry/IShape;");
	private static final ClassDesc CD_INT_ARRAY = ClassDesc.ofDescriptor("[I");
	private static final ClassDesc CD_STRING_ARRAY = ClassDesc.ofDescriptor("[Ljava/lang/String;");
	private static final ClassDesc CD_OBJECT_ARRAY = ClassDesc.ofDescriptor("[Ljava/lang/Object;");
	private static final ClassDesc CD_DOUBLE_ARRAY = ClassDesc.ofDescriptor("[D");
	private static final ClassDesc CD_BOOL_ARRAY = ClassDesc.ofDescriptor("[Z");
	private static final ClassDesc CD_LONG_ARRAY = ClassDesc.ofDescriptor("[J");
	private static final ClassDesc CD_IGRID = ClassDesc.of(IGrid.class.getName());
	private static final ClassDesc CD_IGRID_SOA = ClassDesc.of(IGridColumnStorage.class.getName());
	private static final ClassDesc CD_GRID_VEC_KERNEL = ClassDesc.of(GridVectorKernel.class.getName());
	private static final ClassDesc CD_ICOLOR = ClassDesc.of(IColor.class.getName());
	private static final ClassDesc CD_METHOD_HANDLE = ClassDesc.of(MethodHandle.class.getName());
	private static final ClassDesc CD_FLOW_STATUS = ClassDesc.of(FlowStatus.class.getName());
	private static final ClassDesc CD_LIST = ClassDesc.of(List.class.getName());
	private static final ClassDesc CD_ILIST = ClassDesc.of(IList.class.getName());
	private static final ClassDesc CD_IMAP = ClassDesc.of(IMap.class.getName());
	private static final ClassDesc CD_ITERABLE = ClassDesc.of(Iterable.class.getName());
	private static final ClassDesc CD_ITERATOR = ClassDesc.of(Iterator.class.getName());
	private static final ClassDesc CD_MATH = ClassDesc.of(Math.class.getName());
	private static final ClassDesc CD_OBJECTS = ClassDesc.of(java.util.Objects.class.getName());
	private static final ClassDesc CD_STRING_BUILDER = ClassDesc.of(StringBuilder.class.getName());
	private static final MethodTypeDesc MTD_OBJECTS_EQUALS = MethodTypeDesc.of(CD_boolean, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_NEW_SB =
			MethodTypeDesc.of(CD_STRING_BUILDER, CD_ISCOPE, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_APPEND_GAML_STR =
			MethodTypeDesc.of(CD_STRING_BUILDER, CD_STRING_BUILDER, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_SB_APPEND_STR = MethodTypeDesc.of(CD_STRING_BUILDER, CD_String);
	private static final MethodTypeDesc MTD_SB_APPEND_INT = MethodTypeDesc.of(CD_STRING_BUILDER, CD_int);
	private static final MethodTypeDesc MTD_SB_APPEND_DOUBLE = MethodTypeDesc.of(CD_STRING_BUILDER, CD_double);
	private static final MethodTypeDesc MTD_SB_APPEND_BOOL = MethodTypeDesc.of(CD_STRING_BUILDER, CD_boolean);
	private static final MethodTypeDesc MTD_SB_SET_LENGTH = MethodTypeDesc.of(CD_void, CD_int);
	private static final MethodTypeDesc MTD_SB_IS_EMPTY = MethodTypeDesc.of(CD_boolean);
	private static final MethodTypeDesc MTD_SB_TO_STRING = MethodTypeDesc.of(CD_String);
	private static final MethodTypeDesc MTD_CHUNK_VOID = MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_CHUNK_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_IOBJECT);

	// Method descriptors
	private static final MethodTypeDesc MTD_EXEC = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_EVAL_DOUBLE = MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_EVAL_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_EVAL_BOOL = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_NEEDS_PUSH = MethodTypeDesc.of(CD_boolean);
	private static final MethodTypeDesc MTD_SCOPE_GET_SIM = MethodTypeDesc.of(CD_ISIM_AGENT);
	private static final MethodTypeDesc MTD_SCOPE_BOOL = MethodTypeDesc.of(CD_boolean);
	private static final MethodTypeDesc MTD_SCOPE_VOID = MethodTypeDesc.of(CD_void);
	private static final MethodTypeDesc MTD_EXPR_VALUE = MethodTypeDesc.of(CD_Object, CD_ISCOPE);
	private static final MethodTypeDesc MTD_VAR_SETVAL = MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_boolean);
	private static final MethodTypeDesc MTD_TYPE_DEFAULT = MethodTypeDesc.of(CD_Object, CD_ISCOPE);
	private static final MethodTypeDesc MTD_SCOPE_GET_VAR = MethodTypeDesc.of(CD_Object, CD_String);
	private static final MethodTypeDesc MTD_EXEC_FALLBACK = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISTMT);
	private static final MethodTypeDesc MTD_EXEC_CREATE = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISTMT);
	private static final MethodTypeDesc MTD_EXEC_CREATE_BARE = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_String,
			CD_int, CD_ISTMT_REMOTE, CD_IVAR_EXPR, CD_ISTMT);
	private static final MethodTypeDesc MTD_EXEC_CREATE_INIT = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_String,
			CD_int, CD_STRING_ARRAY, CD_IEXPR_ARRAY, CD_ISTMT_REMOTE, CD_IVAR_EXPR, CD_ISTMT);
	private static final MethodTypeDesc MTD_EXEC_DRAW = MethodTypeDesc.of(CD_boolean, CD_ISTMT_DRAW);
	private static final MethodTypeDesc MTD_IS_EXEC_FAILED = MethodTypeDesc.of(CD_boolean, CD_Object);

	private static final MethodTypeDesc MTD_BOX_INT = MethodTypeDesc.of(CD_Integer, CD_int);
	private static final MethodTypeDesc MTD_BOX_DOUBLE = MethodTypeDesc.of(CD_Double, CD_double);
	private static final MethodTypeDesc MTD_BOX_BOOL = MethodTypeDesc.of(CD_Boolean, CD_boolean);
	private static final MethodTypeDesc MTD_TO_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_TO_DOUBLE = MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_TO_BOOL = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_CAST_LOCAL = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ITYPE, CD_Object);

	private static final MethodTypeDesc MTD_READ_INT_SLOT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOUBLE_SLOT =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_BOOL_SLOT =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_OBJ_SLOT =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);

	private static final MethodTypeDesc MTD_WRITE_INT_SLOT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_int, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_DOUBLE_SLOT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_double, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_BOOL_SLOT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_ICLASS, CD_int, CD_int, CD_boolean, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_OBJ_SLOT = MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT,
			CD_ICLASS, CD_int, CD_int, CD_Object, CD_ITYPE, CD_IVAR_EXPR);

	private static final MethodTypeDesc MTD_READ_GLOBAL_INT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_GLOBAL_DOUBLE =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_GLOBAL_BOOL =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_GLOBAL_OBJ =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_INT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_DOUBLE =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_BOOL =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_OBJ =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_CLOCK_OBJ =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_CLOCK_INT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_CLOCK_DOUBLE =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_DOUBLE_VAR =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_INT_VAR =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_BOOL_VAR =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_SIM_VAR =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);

	private static final MethodTypeDesc MTD_WRITE_GLOBAL_INT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_int, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_GLOBAL_DOUBLE =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_double, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_GLOBAL_BOOL =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_ICLASS, CD_int, CD_int, CD_boolean, CD_IVAR_EXPR);
	private static final MethodTypeDesc MTD_WRITE_GRID_COLOR =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_Object, CD_IVAR_EXPR);

	private static final MethodTypeDesc MTD_BUILTIN_OBJ = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IOBJECT, CD_IEXPR);
	private static final MethodTypeDesc MTD_BUILTIN_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_IOBJECT, CD_IEXPR);

	private static final MethodTypeDesc MTD_CALL_UNARY =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IGAMA_GETTER, CD_String, CD_Object);
	private static final MethodTypeDesc MTD_CALL_BINARY =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IGAMA_GETTER, CD_String, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_CALL_TERNARY =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IGAMA_GETTER, CD_String, CD_Object, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_CALL_QUATERNARY = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IGAMA_GETTER,
			CD_String, CD_Object, CD_Object, CD_Object, CD_Object);

	private static final MethodTypeDesc MTD_DIV_DOUBLE = MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_double, CD_double);
	private static final MethodTypeDesc MTD_DIV_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_int, CD_int);
	private static final MethodTypeDesc MTD_SCOPE_D_D = MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_double);
	private static final MethodTypeDesc MTD_D_D = MethodTypeDesc.of(CD_double, CD_double);
	private static final MethodTypeDesc MTD_DD_D = MethodTypeDesc.of(CD_double, CD_double, CD_double);
	private static final MethodTypeDesc MTD_II_I = MethodTypeDesc.of(CD_int, CD_int, CD_int);
	private static final MethodTypeDesc MTD_I_I = MethodTypeDesc.of(CD_int, CD_int);
	private static final MethodTypeDesc MTD_D_I = MethodTypeDesc.of(CD_int, CD_double);
	private static final MethodTypeDesc MTD_DD_Z = MethodTypeDesc.of(CD_boolean, CD_double, CD_double);

	private static final MethodTypeDesc MTD_EXTRACT_OVER_ARRAY =
			MethodTypeDesc.of(CD_ISHAPE_ARRAY, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_EXTRACT_RA_LIST = MethodTypeDesc.of(CD_LIST, CD_Object);
	private static final MethodTypeDesc MTD_TO_ITERABLE = MethodTypeDesc.of(CD_ITERABLE, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_LIST_SIZE = MethodTypeDesc.of(CD_int);
	private static final MethodTypeDesc MTD_LIST_GET = MethodTypeDesc.of(CD_Object, CD_int);
	private static final MethodTypeDesc MTD_ITERATOR = MethodTypeDesc.of(CD_ITERATOR);
	private static final MethodTypeDesc MTD_HAS_NEXT = MethodTypeDesc.of(CD_boolean);
	private static final MethodTypeDesc MTD_NEXT = MethodTypeDesc.of(CD_Object);

	private static final MethodTypeDesc MTD_SCOPE_PUSH_SYM = MethodTypeDesc.of(CD_void, CD_ISYM);
	private static final MethodTypeDesc MTD_SCOPE_POP_SYM = MethodTypeDesc.of(CD_void, CD_ISYM);
	private static final MethodTypeDesc MTD_SCOPE_PUSH_OBJ = MethodTypeDesc.of(CD_boolean, CD_IOBJECT);
	private static final MethodTypeDesc MTD_SCOPE_POP_OBJ = MethodTypeDesc.of(CD_void, CD_IOBJECT);
	private static final MethodTypeDesc MTD_SCOPE_ADD_VAR = MethodTypeDesc.of(CD_void, CD_String, CD_Object);
	private static final MethodTypeDesc MTD_GET_CLEAR_FLOW = MethodTypeDesc.of(CD_FLOW_STATUS);
	private static final MethodTypeDesc MTD_CAN_DIRECT_SELF = MethodTypeDesc.of(CD_boolean, CD_IOBJECT, CD_ICLASS);
	private static final MethodTypeDesc MTD_CAN_DIRECT_REMOTE =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object, CD_ICLASS);
	private static final ClassDesc CD_POLY_CACHE = ClassDesc.of(CompiledAction.PolyCache.class.getName());
	private static final MethodTypeDesc MTD_POLY_0 = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_POLY_1 = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_POLY_2 =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_POLY_N =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_OBJECT_ARRAY);
	private static final ClassDesc CD_FRAME_CACHE = ClassDesc.of(BytecodeRuntime.FrameCache.class.getName());
	private static final MethodTypeDesc MTD_FRAME_BORROW = MethodTypeDesc.of(CD_Object);
	private static final MethodTypeDesc MTD_FRAME_RELEASE = MethodTypeDesc.of(CD_void, CD_Object);
	private static final ClassDesc CD_INT_SORT_BUF = ClassDesc.of(BytecodeRuntime.IntSortBuffer.class.getName());
	private static final ClassDesc CD_DBL_SORT_BUF = ClassDesc.of(BytecodeRuntime.DoubleSortBuffer.class.getName());
	private static final ClassDesc CD_OBJ_SORT_BUF = ClassDesc.of(BytecodeRuntime.ObjSortBuffer.class.getName());
	private static final MethodTypeDesc MTD_SORT_INIT = MethodTypeDesc.of(CD_void, CD_int);
	private static final MethodTypeDesc MTD_INT_SORT_ADD = MethodTypeDesc.of(CD_void, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_DBL_SORT_ADD = MethodTypeDesc.of(CD_void, CD_Object, CD_double);
	private static final MethodTypeDesc MTD_OBJ_SORT_ADD = MethodTypeDesc.of(CD_void, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_SORT_FINISH = MethodTypeDesc.of(CD_ILIST, CD_Object, CD_ITYPE);
	private static final MethodTypeDesc MTD_MAP_KEYS_ITER = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_MAP_CONTAINS_KEY =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_READ_GLOBAL_VAR =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISIM_AGENT, CD_ICLASS, CD_IVARIABLE, CD_IEXPR);
	private static final MethodTypeDesc MTD_DIST_LOC =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_BORROW_INT_SORT = MethodTypeDesc.of(CD_INT_SORT_BUF, CD_int);
	private static final MethodTypeDesc MTD_BORROW_DBL_SORT = MethodTypeDesc.of(CD_DBL_SORT_BUF, CD_int);
	private static final MethodTypeDesc MTD_BORROW_OBJ_SORT = MethodTypeDesc.of(CD_OBJ_SORT_BUF, CD_int);
	private static final MethodTypeDesc MTD_EXEC_ASK =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_ISTMT_REMOTE, CD_ISTMT);
	private static final MethodTypeDesc MTD_EXEC_ASK_PAR = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object,
			CD_Object, CD_IEXPR, CD_ISTMT_REMOTE, CD_ISTMT);
	private static final MethodTypeDesc MTD_CAN_EXEC_WORLD = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_IOBJECT);
	private static final MethodTypeDesc MTD_EXEC_WORLD_REFLEX = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IOBJECT,
			CD_COMPILED_EXPR, CD_IEXPR, CD_COMPILED_STMT, CD_ISTMT, CD_boolean);
	private static final MethodTypeDesc MTD_SCOPE_CUR_OBJ = MethodTypeDesc.of(CD_IOBJECT);

	// Stage 4A: Dot-attribute access, iterator, and list/map literal descriptors
	private static final ClassDesc CD_MINIMAL_AGENT = ClassDesc.of("gama.core.agent.MinimalAgent");
	private static final MethodTypeDesc MTD_MA_GET_SPECIES =
			MethodTypeDesc.of(ClassDesc.of(ISpecies.class.getName()));
	private static final MethodTypeDesc MTD_MA_IS_SLOT_INIT = MethodTypeDesc.of(CD_boolean, CD_int);
	private static final MethodTypeDesc MTD_MA_GET_INT_SLOT = MethodTypeDesc.of(CD_int, CD_int);
	private static final MethodTypeDesc MTD_MA_GET_DOUBLE_SLOT = MethodTypeDesc.of(CD_double, CD_int);
	private static final MethodTypeDesc MTD_MA_GET_BOOL_SLOT = MethodTypeDesc.of(CD_boolean, CD_int);
	private static final MethodTypeDesc MTD_MA_GET_OBJ_SLOT = MethodTypeDesc.of(CD_Object, CD_int);
	private static final MethodTypeDesc MTD_MA_SET_INT_SLOT = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_int);
	private static final MethodTypeDesc MTD_MA_SET_DOUBLE_SLOT = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_double);
	private static final MethodTypeDesc MTD_MA_SET_BOOL_SLOT = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_boolean);
	private static final MethodTypeDesc MTD_MA_SET_OBJ_SLOT = MethodTypeDesc.of(CD_void, CD_int, CD_int, CD_Object);
	private static final MethodTypeDesc MTD_MATCH_MA =
			MethodTypeDesc.of(CD_MINIMAL_AGENT, CD_IOBJECT, CD_ICLASS);
	private static final MethodTypeDesc MTD_CAN_DIRECT_SELF_FAST =
			MethodTypeDesc.of(CD_boolean, CD_MINIMAL_AGENT, CD_IOBJECT, CD_ICLASS);
	private static final MethodTypeDesc MTD_READ_DOT_VAR =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_ICLASS, CD_IVARIABLE, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_DOUBLE_VAR =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_INT_VAR =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_BOOL_VAR =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object, CD_ICLASS, CD_ATTR_DECL, CD_IEXPR);
	private static final MethodTypeDesc MTD_SUM_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_SUM_DOUBLE = MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_READ_DOT_INT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_DOUBLE =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_BOOL =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_OBJ =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_READ_DOT_BUILTIN_OBJ =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_IEXPR);

	// Roadmap #11: SoA Grid stepping & SIMD vector kernel descriptors
	private static final MethodTypeDesc MTD_RESOLVE_SOA_GRID_RANGE =
			MethodTypeDesc.of(CD_IGRID, CD_ISCOPE, CD_ISPECIES, CD_ISHAPE_ARRAY, CD_int, CD_int, CD_boolean);
	private static final MethodTypeDesc MTD_EXEC_VEC_KERNEL =
			MethodTypeDesc.of(CD_boolean, CD_GRID_VEC_KERNEL, CD_ISCOPE, CD_IGRID, CD_IGRID_SOA, CD_int);
	private static final MethodTypeDesc MTD_GRID_GET_SOA = MethodTypeDesc.of(CD_IGRID_SOA);
	private static final MethodTypeDesc MTD_GRID_GET_VALS = MethodTypeDesc.of(CD_DOUBLE_ARRAY);
	private static final MethodTypeDesc MTD_GRID_GET_PIXELS = MethodTypeDesc.of(CD_INT_ARRAY);
	private static final MethodTypeDesc MTD_GRID_GET_COLS = MethodTypeDesc.of(CD_int, CD_ISCOPE);
	private static final MethodTypeDesc MTD_SOA_INT_COL = MethodTypeDesc.of(CD_INT_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_SOA_DBL_COL = MethodTypeDesc.of(CD_DOUBLE_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_SOA_BOOL_COL = MethodTypeDesc.of(CD_BOOL_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_SOA_OBJ_COL = MethodTypeDesc.of(CD_OBJECT_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_SOA_INIT_MASK0 = MethodTypeDesc.of(CD_LONG_ARRAY);
	private static final MethodTypeDesc MTD_SOA_FULLY_INIT = MethodTypeDesc.of(CD_long);
	private static final MethodTypeDesc MTD_SOA_MARK_SLOT = MethodTypeDesc.of(CD_void, CD_int, CD_int);
	private static final MethodTypeDesc MTD_SOA_IS_INIT = MethodTypeDesc.of(CD_boolean, CD_int, CD_int);
	private static final MethodTypeDesc MTD_COLOR_TO_RGB = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_RGB_TO_COLOR = MethodTypeDesc.of(CD_ICOLOR, CD_int);
	private static final MethodTypeDesc MTD_READ_SOA_FB =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_ISHAPE_ARRAY, CD_int, CD_IEXPR);
	private static final MethodTypeDesc MTD_STEP_BATCH_CALL =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ISHAPE_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_READ_DOT_BUILTIN_INT =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_IEXPR);
	private static final MethodTypeDesc MTD_WRITE_DOT_INT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_int, CD_String);
	private static final MethodTypeDesc MTD_WRITE_DOT_DOUBLE =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_double, CD_String);
	private static final MethodTypeDesc MTD_WRITE_DOT_BOOL =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_boolean, CD_String);
	private static final MethodTypeDesc MTD_WRITE_DOT_OBJ =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_ICLASS, CD_int, CD_int, CD_Object, CD_ITYPE, CD_String);
	private static final MethodTypeDesc MTD_WRITE_DOT_FB =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_Object, CD_String, CD_Object);

	private static final MethodTypeDesc MTD_REQUIRE_CONTAINER = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_CREATE_WHERE_LIST = MethodTypeDesc.of(CD_ILIST, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_CREATE_TYPED_LIST = MethodTypeDesc.of(CD_ILIST, CD_ITYPE, CD_int);
	private static final MethodTypeDesc MTD_CREATE_MAP_TYPE = MethodTypeDesc.of(CD_IMAP, CD_ITYPE, CD_int);
	private static final MethodTypeDesc MTD_COERCE_EACH = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_ITYPE);
	private static final MethodTypeDesc MTD_LIST_ADD = MethodTypeDesc.of(CD_boolean, CD_Object);
	private static final MethodTypeDesc MTD_MAP_PUT = MethodTypeDesc.of(CD_Object, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_DOUBLE_COMPARE = MethodTypeDesc.of(CD_int, CD_double, CD_double);
	private static final MethodTypeDesc MTD_SCOPE_GET_EACH = MethodTypeDesc.of(CD_Object, CD_String);
	private static final MethodTypeDesc MTD_SCOPE_SET_EACH = MethodTypeDesc.of(CD_void, CD_String, CD_Object);

	// Stage 4B: Fused species step descriptors
	private static final MethodTypeDesc MTD_STEP_BATCH =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ISHAPE_ARRAY, CD_int);
	private static final MethodTypeDesc MTD_STEP_BATCH_RANGE =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_ISHAPE_ARRAY, CD_int, CD_int);
	private static final MethodTypeDesc MTD_CAN_DIRECT_STEP = MethodTypeDesc.of(CD_boolean, CD_IAGENT, CD_ISPECIES);
	private static final MethodTypeDesc MTD_STEP_FALLBACK = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_IAGENT);
	private static final MethodTypeDesc MTD_HANDLE_STEP_EX =
			MethodTypeDesc.of(CD_boolean, CD_ISCOPE, ClassDesc.of(Throwable.class.getName()));
	private static final MethodTypeDesc MTD_AGENT_DEAD = MethodTypeDesc.of(CD_boolean);
	private static final MethodTypeDesc MTD_CLAMP_III = MethodTypeDesc.of(CD_int, CD_int, CD_int, CD_int);
	private static final MethodTypeDesc MTD_CLAMP_DDD = MethodTypeDesc.of(CD_double, CD_double, CD_double, CD_double);
	private static final MethodTypeDesc MTD_WRITE_VAR_INT =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_int, CD_int, CD_int, CD_IVARIABLE);
	private static final MethodTypeDesc MTD_WRITE_VAR_DOUBLE =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_int, CD_int, CD_double, CD_IVARIABLE);
	private static final MethodTypeDesc MTD_WRITE_VAR_BOOL =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_int, CD_int, CD_boolean, CD_IVARIABLE);
	private static final MethodTypeDesc MTD_WRITE_VAR_OBJ =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_int, CD_int, CD_Object, CD_ITYPE, CD_IVARIABLE);
	private static final MethodTypeDesc MTD_WRITE_VAR_FB =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_Object, CD_IVARIABLE);
	private static final MethodTypeDesc MTD_EXEC_REFLEX_COMPILED =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IOBJECT, CD_COMPILED_STMT, CD_ISTMT);

	// Stage 4C: Compiled try/catch & switch/match descriptors
	private static final MethodTypeDesc MTD_ENTER_CATCH =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, ClassDesc.of(Throwable.class.getName()));
	private static final MethodTypeDesc MTD_MATCH_EQUALS = MethodTypeDesc.of(CD_boolean, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_MATCH_MATCHES = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object);

	// Stage 5A: Container mutation & zero-allocation indexing descriptors
	private static final MethodTypeDesc MTD_APPLY_EVALUATED =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_LIST_AT_INT = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_LIST_AT_INT_PRIM =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_LIST_AT_DBL_PRIM =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_EXTRACT_PRIM_INT_ARR = MethodTypeDesc.of(CD_INT_ARRAY, CD_Object);
	private static final MethodTypeDesc MTD_EXTRACT_PRIM_DBL_ARR = MethodTypeDesc.of(CD_DOUBLE_ARRAY, CD_Object);
	private static final ClassDesc CD_IPOINT = ClassDesc.of(gama.api.types.geometry.IPoint.class.getName());
	private static final MethodTypeDesc MTD_CREATE_POINT2 = MethodTypeDesc.of(CD_IPOINT, CD_double, CD_double);
	private static final MethodTypeDesc MTD_CREATE_POINT3 =
			MethodTypeDesc.of(CD_IPOINT, CD_double, CD_double, CD_double);
	private static final MethodTypeDesc MTD_POINT_BIN = MethodTypeDesc.of(CD_IPOINT, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_POINT_OFFSET3 =
			MethodTypeDesc.of(CD_IPOINT, CD_ISCOPE, CD_Object, CD_double, CD_double, CD_double);
	private static final MethodTypeDesc MTD_LIST_ADD_INT = MethodTypeDesc.of(CD_void, CD_ILIST, CD_int);
	private static final MethodTypeDesc MTD_LIST_ADD_DOUBLE = MethodTypeDesc.of(CD_void, CD_ILIST, CD_double);
	private static final MethodTypeDesc MTD_LIST_COPY_BETWEEN =
			MethodTypeDesc.of(CD_ILIST, CD_ISCOPE, CD_Object, CD_int, CD_int);
	private static final MethodTypeDesc MTD_LIST_APPEND_DOUBLE =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_double, CD_CONTAINER_STMT);
	private static final MethodTypeDesc MTD_LIST_APPEND_INT =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_int, CD_CONTAINER_STMT);
	private static final MethodTypeDesc MTD_LIST_PUT_DOUBLE =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_int, CD_double, CD_CONTAINER_STMT);
	private static final MethodTypeDesc MTD_LIST_PUT_INT =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_int, CD_int, CD_CONTAINER_STMT);
	private static final MethodTypeDesc MTD_REDUCE_EMPTY =
			MethodTypeDesc.of(ClassDesc.of(gama.api.exceptions.GamaRuntimeException.class.getName()), CD_ISCOPE);
	private static final MethodTypeDesc MTD_MAP_AT = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_MAP_AT_DOUBLE =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_MAP_AT_DOUBLE_HASH =
			MethodTypeDesc.of(CD_double, CD_ISCOPE, CD_Object, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_MAP_AT_INT = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_Object);
	private static final MethodTypeDesc MTD_MAP_AT_INT_HASH =
			MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object, CD_Object, CD_int);
	private static final MethodTypeDesc MTD_OBJ_HASHCODE = MethodTypeDesc.of(CD_int);
	private static final MethodTypeDesc MTD_MATRIX_AT_INT =
			MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object, CD_int, CD_int);
	private static final MethodTypeDesc MTD_CONT_LEN = MethodTypeDesc.of(CD_int, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_CONT_EMPTY = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_Object);
	private static final MethodTypeDesc MTD_STR_LEN = MethodTypeDesc.of(CD_int, CD_Object);
	private static final MethodTypeDesc MTD_STR_EMPTY = MethodTypeDesc.of(CD_boolean, CD_Object);

	// Stage 5D: Direct primitive/skill Java action invocation descriptors
	private static final MethodTypeDesc MTD_INVOKE_PRIM_SELF = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_IOBJECT,
			CD_ICLASS, CD_PRIM_STMT, CD_String, CD_STRING_ARRAY, CD_OBJECT_ARRAY);
	private static final MethodTypeDesc MTD_INVOKE_PRIM_REMOTE = MethodTypeDesc.of(CD_Object, CD_ISCOPE, CD_Object,
			CD_ICLASS, CD_PRIM_STMT, CD_String, CD_STRING_ARRAY, CD_OBJECT_ARRAY);
	private static final MethodTypeDesc MTD_INVOKE_TYPED_PRIM_SELF = MethodTypeDesc.of(CD_Object, CD_ISCOPE,
			CD_IOBJECT, CD_ICLASS, CD_PRIM_STMT, CD_String, CD_STRING_ARRAY, CD_INT_ARRAY, CD_OBJECT_ARRAY);
	private static final MethodTypeDesc MTD_INVOKE_TYPED_PRIM_REMOTE = MethodTypeDesc.of(CD_Object, CD_ISCOPE,
			CD_Object, CD_ICLASS, CD_PRIM_STMT, CD_String, CD_STRING_ARRAY, CD_INT_ARRAY, CD_OBJECT_ARRAY);

	// Stage 6B: Fused whole-species FSM stepping descriptors
	private static final MethodTypeDesc MTD_FSM_GET_STATE = MethodTypeDesc.of(CD_String, CD_ISCOPE, CD_IAGENT);
	private static final MethodTypeDesc MTD_FSM_IS_ENTER = MethodTypeDesc.of(CD_boolean, CD_ISCOPE, CD_IAGENT);
	private static final MethodTypeDesc MTD_FSM_CLEAR_ENTER = MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IAGENT);
	private static final MethodTypeDesc MTD_FSM_SET_STATE =
			MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IAGENT, CD_String, CD_boolean);
	private static final MethodTypeDesc MTD_STR_EQUALS = MethodTypeDesc.of(CD_boolean, CD_Object);

	private GamlBytecodeCompiler() {}

	/**
	 * Returns the declared GAML types of the formal parameters of {@code action}, in the order of
	 * {@link ActionStatement#getFormalNames()}, falling back to the type of the default expression when the
	 * description does not declare one. Returns {@code null} when the action has no parameter.
	 */
	static IType<?>[] formalTypesOf(final ActionStatement action) {
		final String[] names = action.getFormalNames();
		if (names == null) return null;
		final IExpression<?>[] defaults = action.getFormalDefaultExprs();
		final Map<String, IType<?>> declared = new HashMap<>(names.length * 2);
		if (action.getDescription() instanceof IStatementDescription sd) {
			for (final IDescription arg : sd.getFormalArgs()) {
				if (arg != null && arg.getName() != null) { declared.put(arg.getName(), arg.getGamlType()); }
			}
		}
		final IType<?>[] types = new IType<?>[names.length];
		for (int i = 0; i < names.length; i++) {
			IType<?> t = declared.get(names[i]);
			if (t == null && defaults != null && defaults[i] != null) { t = defaults[i].getGamlType(); }
			types[i] = t;
		}
		return types;
	}

	/** Returns true when the current thread is actively compiling {@code action} (recursion cycle guard). */
	public static boolean isCompilingAction(final ActionStatement action) {
		return action != null && COMPILING_ACTIONS.get().contains(action);
	}

	/** Resolves the concrete {@link IClass} (species or GAML class) for a compile-time expression type, or null. */
	static IClass resolveSpeciesForType(final IType<?> type, final IClass ownerClass, final IClass modelSpecies) {
		if (type == null) return null;
		String spName = type.getSpeciesName();
		if (spName == null) { spName = type.getName(); }
		if (spName == null) return null;
		if (ownerClass != null && spName.equals(ownerClass.getName())) return ownerClass;
		if (modelSpecies != null && spName.equals(modelSpecies.getName())) return modelSpecies;
		if (modelSpecies instanceof IModelSpecies ms) {
			final IClass sp = ms.getSpecies(spName);
			if (sp != null) return sp;
			return ms.getClass(spName);
		}
		return null;
	}

	/** Extracts the constant iterator variable name ({@code each} or custom alias) from a 3-arg iterator operator. */
	static String extractIteratorEachName(final IOperator<?> op) {
		if (op == null) return null;
		final IExpression<?> arg0 = op.arg(0);
		if (arg0 == null || !arg0.isConst()) return null;
		final Object val = arg0.getConstValue();
		return val instanceof String s ? s : null;
	}

	/**
	 * Classifies a 3-arg GAML iterator operator for Stage 4A bytecode compilation, or returns {@code null} when the
	 * operator should fall back to {@code IExpression.value(scope)}.
	 */
	static IteratorKind resolveIteratorKind(final IOperator<?> op, final IArtefact.Operator proto) {
		if (op == null || proto == null || !proto.isIterator() || proto.getSignature() == null
				|| proto.getSignature().size() != 3)
			return null;
		if (extractIteratorEachName(op) == null || op.arg(1) == null || op.arg(2) == null) return null;
		final String name = op.getName();
		if (name == null) return null;
		final int retId = op.getGamlType() == null ? IType.NONE : op.getGamlType().id();
		return switch (name) {
			case "where", "select" -> retId == IType.LIST ? IteratorKind.WHERE : null;
			// Skip matrix/field/grid-species overloads of collect which return IMatrix rather than IList.
			case "collect" -> retId == IType.LIST
					&& (op.arg(1).getGamlType() == null || !op.arg(1).getGamlType().isGridSpecies())
							? IteratorKind.COLLECT : null;
			case "count" -> retId == IType.INT ? IteratorKind.COUNT : null;
			case "first_with" -> IteratorKind.FIRST_WITH;
			case "last_with" -> IteratorKind.LAST_WITH;
			case "one_matches", "one_verifies" -> retId == IType.BOOL ? IteratorKind.ONE_MATCHES : null;
			case "all_match", "all_verify" -> retId == IType.BOOL ? IteratorKind.ALL_MATCH : null;
			case "none_matches", "none_verifies" -> retId == IType.BOOL ? IteratorKind.NONE_MATCHES : null;
			case "sum_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.SUM_OF : null;
			}
			case "mean_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.MEAN_OF : null;
			}
			case "product_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.PRODUCT_OF : null;
			}
			case "with_max_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.WITH_MAX_OF : null;
			}
			case "with_min_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.WITH_MIN_OF : null;
			}
			case "max_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.MAX_OF : null;
			}
			case "min_of" -> {
				final int bodyId = op.arg(2).getGamlType() == null ? IType.NONE : op.arg(2).getGamlType().id();
				yield (bodyId == IType.INT || bodyId == IType.FLOAT) ? IteratorKind.MIN_OF : null;
			}
			case "sort_by", "sort" -> retId == IType.LIST ? IteratorKind.SORT_BY : null;
			default -> null;
		};
	}

	/**
	 * Returns true when {@code op} is a 3-arg or 4-arg {@code reduce} or {@code scan} fold iterator eligible for
	 * native bytecode compilation.
	 */
	static boolean isCompilableFoldOperator(final IOperator<?> op, final IArtefact.Operator proto) {
		if (op == null || proto == null || !proto.isIterator() || proto.getSignature() == null) return false;
		final int arity = proto.getSignature().size();
		if (arity != 3 && arity != 4) return false;
		final String name = op.getName();
		if (!"reduce".equals(name) && !"scan".equals(name)) return false;
		if (extractIteratorEachName(op) == null || op.arg(1) == null || op.arg(arity - 1) == null) return false;
		return arity != 4 || op.arg(2) != null;
	}

	/**
	 * Returns true only for true dot-attribute expressions ({@code owner.attr}, i.e. {@code BinaryVarOperator}),
	 * excluding leaf {@code TypeAttributeExpression}/{@code GlobalVariableExpression}/{@code SpeciesAttributeExpression}
	 * whose {@link IVarExpression#getOwner()} returns a synthetic owner while {@link IVarExpression#getVar()} returns
	 * {@code this}.
	 */
	public static boolean isDotVarAccess(final IVarExpression<?> ve) {
		return ve != null && ve.getOwner() != null && ve.getVar() != null && ve.getVar() != ve;
	}

	/**
	 * Returns true when an iterator body contains any fallback or lazy sub-expression that reads {@code eachName} from
	 * {@link IScope#getEach(String)} rather than our compiled JVM local register.
	 */
	static boolean bodyNeedsScopeEach(final IExpression<?> expr, final String eachName, final IClass ownerClass,
			final IClass modelSpecies) {
		if (expr == null || isSafeCompileTimeConst(expr)) return false;
		if (expr instanceof IVarExpression<?> ve) {
			if (ve.isEach()) return false;
			if (isDotVarAccess(ve)) return bodyNeedsScopeEach(ve.getOwner(), eachName, ownerClass, modelSpecies);
			return false;
		}
		if (expr instanceof IExpression.ActionCall ac
				&& (resolveDirectActionCall(ac, ownerClass, modelSpecies) != null
						|| resolvePrimitiveActionCall(ac, ownerClass, modelSpecies) != null)) {
			if (!ac.isTargetCurrent() && bodyNeedsScopeEach(ac.getTarget(), eachName, ownerClass, modelSpecies))
				return true;
			final IExpression<?>[] args = ac.getArgExprs();
			if (args != null) {
				for (final IExpression<?> a : args) {
					if (bodyNeedsScopeEach(a, eachName, ownerClass, modelSpecies)) return true;
				}
			}
			return false;
		}
		if (expr instanceof IExpression.List listExpr) {
			final IExpression<?>[] elems = listExpr.getElements();
			if (elems != null && elems.length <= MAX_INLINED_LITERAL_ENTRIES) {
				for (final IExpression<?> e : elems) {
					if (bodyNeedsScopeEach(e, eachName, ownerClass, modelSpecies)) return true;
				}
				return false;
			}
		}
		if (expr instanceof IExpression.Map mapExpr) {
			final IExpression<?>[] keys = mapExpr.getKeys();
			final IExpression<?>[] vals = mapExpr.getValues();
			if (keys != null && vals != null && keys.length == vals.length
					&& keys.length <= MAX_INLINED_LITERAL_ENTRIES) {
				for (int i = 0; i < keys.length; i++) {
					if (bodyNeedsScopeEach(keys[i], eachName, ownerClass, modelSpecies)
							|| bodyNeedsScopeEach(vals[i], eachName, ownerClass, modelSpecies))
						return true;
				}
				return false;
			}
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto) {
			final int arity = proto.getSignature() == null ? 0 : proto.getSignature().size();
			final String opName = op.getName();
			if ("?".equals(opName) && arity == 2 && op.arg(1) instanceof IOperator<?> colonOp
					&& ":".equals(colonOp.getName()))
				return bodyNeedsScopeEach(op.arg(0), eachName, ownerClass, modelSpecies)
						|| bodyNeedsScopeEach(colonOp.arg(0), eachName, ownerClass, modelSpecies)
						|| bodyNeedsScopeEach(colonOp.arg(1), eachName, ownerClass, modelSpecies);
			if (("and".equals(opName) || "or".equals(opName)) && arity == 2
					&& op.getGamlType().id() == IType.BOOL)
				return bodyNeedsScopeEach(op.arg(0), eachName, ownerClass, modelSpecies)
						|| bodyNeedsScopeEach(op.arg(1), eachName, ownerClass, modelSpecies);
			if (resolveIteratorKind(op, proto) != null) {
				if (bodyNeedsScopeEach(op.arg(1), eachName, ownerClass, modelSpecies)) return true;
				final String innerName = extractIteratorEachName(op);
				if (eachName.equals(innerName)) return false;
				return bodyNeedsScopeEach(op.arg(2), eachName, ownerClass, modelSpecies);
			}
			if (isCompilableFoldOperator(op, proto)) {
				if (bodyNeedsScopeEach(op.arg(1), eachName, ownerClass, modelSpecies)) return true;
				if (arity == 4 && bodyNeedsScopeEach(op.arg(2), eachName, ownerClass, modelSpecies)) return true;
				final String innerName = extractIteratorEachName(op);
				if (eachName.equals(innerName) || "@".equals(eachName)) return false;
				return bodyNeedsScopeEach(op.arg(arity - 1), eachName, ownerClass, modelSpecies);
			}
			if (!proto.isIterator() && arity >= 1 && arity <= 4 && proto.getHelper() != null) {
				final boolean[] lazy = proto.getLazyness();
				for (int i = 0; i < arity; i++) {
					final IExpression<?> child = op.arg(i);
					final boolean isLazy = lazy != null && i < lazy.length && lazy[i];
					if (isLazy) {
						if (containsEachRef(child, eachName)) return true;
					} else if (bodyNeedsScopeEach(child, eachName, ownerClass, modelSpecies)) return true;
				}
				return false;
			}
		}
		return containsEachRef(expr, eachName);
	}

	private static boolean containsEachRef(final IExpression<?> expr, final String eachName) {
		if (expr == null) return false;
		return expr.findAny(e -> e instanceof IVarExpression<?> ve && ve.isEach() && eachName.equals(ve.getName()));
	}

	private static boolean isBuiltinSimClockName(final String name) {
		return ISimulationAgent.CURRENT_DATE.equals(name) || IKeyword.CYCLE.equals(name)
				|| IKeyword.STEP.equals(name) || ISimulationAgent.TIME.equals(name);
	}

	/**
	 * Returns true when {@code expr} reads a global variable of {@code modelSpecies} that benefits from a hoisted
	 * {@link ISimulationAgent} reference (slotted global, built-in clock global, or global {@code function:}).
	 */
	private static boolean exprUsesGlobalSlot(final IExpression<?> expr, final IClass modelSpecies) {
		if (expr == null || modelSpecies == null) return false;
		return expr.findAny(e -> {
			if (!(e instanceof IVarExpression<?> ve) || ve.isEach() || isDotVarAccess(ve)
					|| ve.getCategory() != IVarExpression.Category.GLOBAL)
				return false;
			return modelSpecies.getVar(ve.getName()) != null;
		});
	}

	/** Returns true when {@code target} has at least one direct subspecies in {@code modelSpecies}. */
	private static boolean hasSubSpecies(final IClass target, final IClass modelSpecies) {
		if (target == null || !(modelSpecies instanceof gama.api.kernel.species.IModelSpecies ms)) return false;
		for (final ISpecies s : ms.getAllSpecies().values()) {
			if (s.getParent() == target) return true;
		}
		return false;
	}

	/** Returns true when any statement or nested block in {@code stmts} reads a slotted global attribute. */
	private static boolean stmtsUseGlobalSlot(final IStatement[] stmts, final IClass modelSpecies) {
		if (stmts == null || modelSpecies == null) return false;
		for (final IStatement s : stmts) {
			if (s == null) { continue; }
			final var desc = s.getDescription();
			if (desc != null && !desc.visitFacets(
					(k, f) -> !exprUsesGlobalSlot(f == null ? null : f.getExpression(), modelSpecies)))
				return true;
			if (s instanceof AbstractStatementSequence seq && stmtsUseGlobalSlot(seq.getCommands(), modelSpecies))
				return true;
		}
		return false;
	}

	/**
	 * Resolves a GAML {@link IExpression.ActionCall} to a statically known user-defined {@link ActionStatement} and
	 * matched parameter expressions for Stage 3 direct bytecode invocation, or returns {@code null} when the call
	 * should stay on {@code ActionCallOperator}.
	 */
	static ResolvedActionCall resolveDirectActionCall(final IExpression.ActionCall ac, final IClass ownerClass,
			final IClass modelSpecies) {
		if (ac == null || ac.isSuperInvocation()) return null;
		final String actionName = ac.getActionName();
		if (actionName == null) return null;

		final IClass targetSpecies;
		if (ac.isTargetCurrent()) {
			targetSpecies = ownerClass;
		} else {
			final IExpression<?> targetExpr = ac.getTarget();
			if (targetExpr == null) return null;
			targetSpecies = resolveSpeciesForType(targetExpr.getGamlType(), ownerClass, modelSpecies);
		}
		if (targetSpecies == null) return null;

		final IStatement.WithArgs wa = targetSpecies.getAction(actionName);
		if (!(wa instanceof ActionStatement actionStmt) || actionStmt.isSimulationContext()) return null;
		final IStatement[] cmds = actionStmt.getCommands();
		if (cmds == null || cmds.length == 0) return null;

		final String[] formalNames = actionStmt.getFormalNames();
		final IType<?>[] formalTypes = formalTypesOf(actionStmt);
		final IExpression<?>[] formalDefaults = actionStmt.getFormalDefaultExprs();
		final int formalCount = formalNames == null ? 0 : formalNames.length;
		if (formalCount > MAX_DIRECT_ACTION_ARGS) return null;

		final String[] argNames = ac.getArgNames();
		final IExpression<?>[] argExprs = ac.getArgExprs();
		final int passedCount = argNames == null ? 0 : argNames.length;
		if (formalCount == 0) {
			if (passedCount > 0) return null;
			return new ResolvedActionCall(actionStmt, targetSpecies, new IExpression<?>[0], new String[0], new IType<?>[0]);
		}

		final IExpression<?>[] matched = new IExpression<?>[formalCount];
		for (int i = 0; i < passedCount; i++) {
			final String passedName = argNames[i];
			int idx = -1;
			for (int j = 0; j < formalCount; j++) {
				if (formalNames[j].equals(passedName)) {
					idx = j;
					break;
				}
			}
			if (idx < 0) return null;
			matched[idx] = argExprs[i];
		}
		for (int i = 0; i < formalCount; i++) {
			if (matched[i] == null) {
				final IExpression<?> def = formalDefaults != null && i < formalDefaults.length ? formalDefaults[i] : null;
				if (def != null && !isSafeCompileTimeConst(def)) return null;
				matched[i] = def;
			}
		}
		final IType<?>[] types = formalTypes != null && formalTypes.length == formalCount ? formalTypes
				: new IType<?>[formalCount];
		return new ResolvedActionCall(actionStmt, targetSpecies, matched, formalNames, types);
	}

	/**
	 * Whether a bare {@code die} statement in {@code ownerClass} can be compiled to a direct
	 * {@link BytecodeRuntime#invokePrimitiveSelf} call. Requires the {@code die} action visible on the
	 * species to be the built-in {@link PrimitiveStatement} (never a user redefinition of {@code die}),
	 * with a Java helper and a simulation (non-loop) context — the same acceptance conditions as
	 * {@link #resolvePrimitiveActionCall} for a self-targeted {@code do die} call.
	 */
	static boolean isNativeDieCompilable(final IClass ownerClass) {
		if (ownerClass == null) return false;
		final IStatement.WithArgs wa = ownerClass.getAction("die");
		return wa instanceof PrimitiveStatement prim && prim.getHelper() != null && !prim.isSimulationContext();
	}

	/**
	 * Resolves a GAML {@link IExpression.ActionCall} to a statically known Java {@link PrimitiveStatement} (e.g.
	 * {@code wander}, {@code goto}, {@code move}, {@code die}) for Stage 5D direct bytecode invocation, or returns
	 * {@code null} when the call should stay on {@code ActionCallOperator}.
	 */
	static ResolvedPrimitiveCall resolvePrimitiveActionCall(final IExpression.ActionCall ac, final IClass ownerClass,
			final IClass modelSpecies) {
		if (ac == null || ac.isSuperInvocation()) return null;
		final String actionName = ac.getActionName();
		if (actionName == null) return null;

		final IClass targetSpecies;
		if (ac.isTargetCurrent()) {
			targetSpecies = ownerClass;
		} else {
			final IExpression<?> targetExpr = ac.getTarget();
			if (targetExpr == null) return null;
			targetSpecies = resolveSpeciesForType(targetExpr.getGamlType(), ownerClass, modelSpecies);
		}
		if (targetSpecies == null) return null;

		final IStatement.WithArgs wa = targetSpecies.getAction(actionName);
		if (!(wa instanceof PrimitiveStatement prim) || prim.getHelper() == null || prim.isSimulationContext())
			return null;

		final String[] argNames = ac.getArgNames();
		final IExpression<?>[] argExprs = ac.getArgExprs();
		if ((argNames == null) != (argExprs == null)) return null;
		if (argNames != null) {
			if (argNames.length != argExprs.length) return null;
			for (int i = 0; i < argNames.length; i++) {
				if (argNames[i] == null || argExprs[i] == null) return null;
			}
		}
		return new ResolvedPrimitiveCall(prim, targetSpecies, actionName, argNames, argExprs);
	}

	/**
	 * Resolves the highest ancestor species/class that owns {@code action} so an inherited action is compiled once
	 * against its declaring class and shared across all subspecies via polymorphic slot/action dispatch.
	 */
	static IClass resolveActionOwner(final IClass ownerClass, final ActionStatement action) {
		if (ownerClass == null || action == null) return ownerClass;
		final String name = action.getName();
		if (name == null) return ownerClass;
		IClass owner = ownerClass;
		IClass parent = owner.getParent();
		while (parent != null && parent.getAction(name) == action) {
			owner = parent;
			parent = owner.getParent();
		}
		return owner;
	}

	/**
	 * Returns the direct-call binding of {@code action} for {@code ownerClass}, compiling it on first use. The binding
	 * lives in the action's {@link ActionStatement#getDirectCallCache() cache}, which the runtime clears when the
	 * action is reassembled; inherited actions are compiled against their declaring owner and shared by all subspecies.
	 * A decline caused only by an active recursive compilation is not cached.
	 */
	public static CompiledAction getOrCompileDirectAction(final ActionStatement action, final IClass ownerClass,
			final IClass modelSpecies) {
		if (action == null || action.isSimulationContext()) return null;
		final IClass declaringOwner = resolveActionOwner(ownerClass, action);
		final Object cached = action.getDirectCallCache().getForOwner(declaringOwner, modelSpecies, action,
				(accelerator, a, owner, model) -> compileDirectAction(a, owner, model));
		return cached instanceof CompiledAction ca && (ca.ownerClass() == declaringOwner
				|| declaringOwner != null && declaringOwner.extendsClassOrSpecies(ca.ownerClass())) ? ca : null;
	}

	/**
	 * Compiles a user-defined {@link ActionStatement} into a Stage 3 {@link CompiledAction} whose static hidden-class
	 * entry point accepts unboxed JVM parameters directly.
	 */
	public static CompiledAction compileDirectAction(final ActionStatement action, final IClass ownerClass,
			final IClass modelSpecies) {
		if (action == null || ownerClass == null || action.isSimulationContext()
				|| !BytecodeRuntime.isEnabled(ownerClass, modelSpecies))
			return null;
		final IStatement[] commands = action.getCommands();
		if (commands == null || commands.length == 0) return null;
		final Set<ActionStatement> active = COMPILING_ACTIONS.get();
		if (!active.add(action)) return null;
		try {
			final String[] rawNames = action.getFormalNames();
			final int formalCount = rawNames == null ? 0 : rawNames.length;
			if (formalCount > MAX_DIRECT_ACTION_ARGS) return null;

			final String[] formalNames = formalCount == 0 ? new String[0] : rawNames;
			final IType<?>[] rawTypes = formalTypesOf(action);
			final IType<?>[] formalTypes = rawTypes != null && rawTypes.length == formalCount ? rawTypes
					: new IType<?>[formalCount];
			final IExpression<?>[] rawDefaults = action.getFormalDefaultExprs();
			final IExpression<?>[] formalDefaults = rawDefaults != null && rawDefaults.length == formalCount ? rawDefaults
					: new IExpression<?>[formalCount];
			final JvmKind[] formalKinds = new JvmKind[formalCount];
			final Map<String, JvmKind> formalParamMap = new LinkedHashMap<>(formalCount * 2);
			for (int i = 0; i < formalCount; i++) {
				formalKinds[i] = JvmKind.ofType(formalTypes[i]);
				formalParamMap.put(formalNames[i], formalKinds[i]);
			}

			final Analysis analysis = BlockAnalyzer.analyze(action, formalParamMap, ownerClass, modelSpecies);
			if (!analysis.hasCompilableWork()) return null;

			ownerClass.getAttributeLayout();
			if (modelSpecies != null) { modelSpecies.getAttributeLayout(); }

			final IType<?> returnType = action.getDescription() == null ? null : action.getDescription().getGamlType();
			final JvmKind rawRetKind = JvmKind.ofType(returnType);
			// Unbox primitive returns whenever the action unconditionally returns a value and has no fallback statement
			// that could return early through ExecutionScope.
			final JvmKind returnKind =
					!analysis.hasFallbackStatement() && rawRetKind != JvmKind.REF && endsWithUnconditionalReturn(commands)
							? rawRetKind : JvmKind.REF;

			// Compute JVM parameter slot indices for public static invoke(IScope, IObject, P0, P1, ...)
			final int[] paramSlots = new int[formalCount];
			final List<ClassDesc> paramDescs = new ArrayList<>(formalCount + 2);
			final List<Class<?>> paramClasses = new ArrayList<>(formalCount + 2);
			paramDescs.add(CD_ISCOPE);
			paramDescs.add(CD_IOBJECT);
			paramClasses.add(IScope.class);
			paramClasses.add(IObject.class);
			int slotCursor = 2;
			for (int i = 0; i < formalCount; i++) {
				paramSlots[i] = slotCursor;
				slotCursor += formalKinds[i].slotWidth();
				paramDescs.add(classDescFor(formalKinds[i]));
				paramClasses.add(javaClassFor(formalKinds[i]));
			}
			final MethodTypeDesc invokeMtd = MethodTypeDesc.of(classDescFor(returnKind), paramDescs);
			final MethodType invokeMt = MethodType.methodType(javaClassFor(returnKind), paramClasses);

			final Emitter emitter = new Emitter(analysis, ownerClass, modelSpecies, action, formalNames, formalKinds,
					paramSlots, slotCursor, returnKind);
			final String internalName = PKG_INTERNAL + "GamlAct$" + CLASS_COUNTER.incrementAndGet();
			final ClassDesc classDesc = ClassDesc.ofInternalName(internalName);
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, classDesc, CD_Object);

			byte[] bytes = classFile.build(classDesc, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withMethodBody("invoke", invokeMtd,
						ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL, cb -> {
							emitter.emitDirectActionBody(cb, commands, formalNames, formalKinds, paramSlots);
						});
			});
			List<Object> finalClassData = emitter.classData;

			// If the single-method body approaches HotSpot's 8,000-byte HugeMethodLimit, rebuild with an instance
			// frame class and private chunk methods so every method gets Tier-4 C2 JIT compiled.
			if (exceedsMethodBytecodeLimit(classFile, bytes, "invoke")) {
				final Emitter splitEmitter = new Emitter(analysis, ownerClass, modelSpecies, action, formalNames,
						formalKinds, paramSlots, returnKind, classDesc);
				bytes = classFile.build(classDesc, clb -> {
					clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
					clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
					splitEmitter.emitOutlinedDirectActionClass(clb, invokeMtd, commands, formalNames, formalKinds,
							paramSlots);
				});
				finalClassData = splitEmitter.classData;
			}

			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("Direct action bytecode verification failed for " + action.getName() + ": "
							+ errors.get(0));
					return null;
				}
			}

			final MethodHandles.Lookup hidden =
					LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(finalClassData), true);
			final MethodHandle mh = hidden.findStatic(hidden.lookupClass(), "invoke", invokeMt);
			return new CompiledAction(action, ownerClass, mh, formalNames, formalTypes, formalKinds, formalDefaults,
					returnKind, returnType, analysis.needsLocalFrame());
		} catch (final Throwable t) {
			DEBUG.ERR("Direct action compilation skipped for " + action.getName() + ": " + t.getMessage());
			return null;
		} finally {
			active.remove(action);
		}
	}

	private static boolean endsWithUnconditionalReturn(final IStatement[] commands) {
		if (commands == null || commands.length == 0) return false;
		final IStatement last = commands[commands.length - 1];
		return last != null && IKeyword.RETURN.equals(last.getKeyword()) && last.getFacet(IKeyword.VALUE) != null;
	}

	private static ClassDesc classDescFor(final JvmKind kind) {
		return switch (kind) {
			case INT -> CD_int;
			case DOUBLE -> CD_double;
			case BOOL -> CD_boolean;
			case REF -> CD_Object;
		};
	}

	private static Class<?> javaClassFor(final JvmKind kind) {
		return switch (kind) {
			case INT -> int.class;
			case DOUBLE -> double.class;
			case BOOL -> boolean.class;
			case REF -> Object.class;
		};
	}

	/**
	 * Returns {@code true} when {@code methodName}'s compiled bytecode exceeds {@link #HUGE_METHOD_SPLIT_THRESHOLD},
	 * preventing HotSpot's C2 compiler from rejecting the method under {@code HugeMethodLimit} (8,000 B).
	 */
	private static boolean exceedsMethodBytecodeLimit(final ClassFile classFile, final byte[] bytes,
			final String methodName) {
		if (bytes == null || bytes.length <= HUGE_METHOD_SPLIT_THRESHOLD) return false;
		final ClassModel model = classFile.parse(bytes);
		for (final MethodModel mm : model.methods()) {
			if (mm.methodName().equalsString(methodName)) {
				return mm.code().map(c -> ((CodeAttribute) c).codeLength() > HUGE_METHOD_SPLIT_THRESHOLD).orElse(false);
			}
		}
		return false;
	}

	/**
	 * Compiles a GAML statement sequence into a hidden class implementing {@link ICompiledStatement}, or returns
	 * {@code null} if the sequence has no compilable statements or compilation fails.
	 */
	public static CompiledSequence compileSequence(final AbstractStatementSequence sequence,
			final IClass ownerClass, final IClass modelSpecies) {
		if (sequence == null || !BytecodeRuntime.isEnabled(ownerClass, modelSpecies)) return null;
		final IStatement[] commands = sequence.getCommands();
		if (commands == null || commands.length == 0) return null;
		try {
			final Analysis analysis = BlockAnalyzer.analyze(sequence, null, ownerClass, modelSpecies);
			if (!analysis.hasCompilableWork()) return null;
			// Ensure attribute layouts are populated so IVariable slot coordinates are visible to the emitter.
			if (ownerClass != null) { ownerClass.getAttributeLayout(); }
			if (modelSpecies != null) { modelSpecies.getAttributeLayout(); }

			final Emitter emitter = new Emitter(analysis, ownerClass, modelSpecies);
			final String internalName = PKG_INTERNAL + "GamlSeq$" + CLASS_COUNTER.incrementAndGet();
			final ClassDesc classDesc = ClassDesc.ofInternalName(internalName);
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, classDesc, CD_Object);

			byte[] bytes = classFile.build(classDesc, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withInterfaceSymbols(CD_COMPILED_STMT);
				clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
					cb.return_();
				});
				clb.withMethodBody("execute", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
					emitter.emitSequenceBody(cb, commands);
				});
			});
			List<Object> finalClassData = emitter.classData;

			if (exceedsMethodBytecodeLimit(classFile, bytes, "execute")) {
				final Emitter splitEmitter = new Emitter(analysis, ownerClass, modelSpecies, classDesc);
				bytes = classFile.build(classDesc, clb -> {
					clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
					clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
					clb.withInterfaceSymbols(CD_COMPILED_STMT);
					splitEmitter.emitOutlinedSequenceClass(clb, commands);
				});
				finalClassData = splitEmitter.classData;
			}

			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("Bytecode verification failed for " + sequence.getName() + ": " + errors.get(0));
					return null;
				}
			}

			final MethodHandles.Lookup hidden =
					LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(finalClassData), true);
			final ICompiledStatement instance =
					(ICompiledStatement) hidden.lookupClass().getDeclaredConstructor().newInstance();
			return new CompiledSequence(instance, analysis.needsLocalFrame(), analysis.usesMyself());
		} catch (final Throwable t) {
			DEBUG.ERR("Bytecode compilation skipped for " + sequence.getName() + ": " + t.getMessage());
			return null;
		}
	}

	/** Metadata for linking a sequence only after its owning hidden agent class has been defined. */
	public record InlineSequence(String method, IStatement[] commands, boolean needsLocalFrame, boolean usesMyself) {
		public CompiledSequence link(final MethodHandles.Lookup hidden) throws ReflectiveOperationException {
			final MethodHandle handle = hidden.findStatic(hidden.lookupClass(), method,
					MethodType.methodType(Object.class, IScope.class, IObject.class));
			return new CompiledSequence((scope, self) -> {
				try {
					return (Object) handle.invokeExact(scope, self);
				} catch (final RuntimeException | Error e) {
					throw e;
				} catch (final Throwable t) {
					throw gama.api.exceptions.GamaRuntimeException.create(t, scope);
				}
			}, needsLocalFrame, usesMyself);
		}
	}

	/** Emits only the executable body: its existing caller still owns arguments, guards, frames and cleanup. */
	public static InlineSequence emitInlineSequence(final ClassBuilder builder, final ClassDesc agentClass,
			final ClassDesc agentBase, final List<Object> classData, final String method,
			final AbstractStatementSequence sequence, final ISpecies owner, final IClass model,
			final boolean drawsOnly) {
		final IStatement[] commands = sequence.getCommands();
		if (commands == null || commands.length == 0) return null;
		if (drawsOnly) {
			final ClassDesc draw = ClassDesc.of(IStatement.Draw.class.getName());
			builder.withMethodBody(method, MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cb -> {
				final Label end = cb.newLabel();
				for (final IStatement command : commands) {
					cb.aload(0);
					final int index = classData.size();
					classData.add(command);
					cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", draw, index));
					cb.invokeinterface(CD_ISCOPE, "executeDraw", MethodTypeDesc.of(CD_boolean, draw));
					cb.ifeq(end);
				}
				cb.labelBinding(end);
				cb.aconst_null();
				cb.areturn();
			});
			return new InlineSequence(method, commands, true, true);
		}
		final Analysis analysis = BlockAnalyzer.analyze(sequence, null, owner, model);
		if (!analysis.hasCompilableWork()) return null;
		final Emitter emitter = new Emitter(analysis, owner, model, 0, 1, 2, 3, classData);
		emitter.inlineAgentClass = agentClass;
		emitter.inlineAgentBase = agentBase;
		emitter.allocateSequenceLocals();
		builder.withMethodBody(method, MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cb -> {
			emitter.initTypedSelf(cb);
			emitter.emitSequenceBody(cb, commands);
		});
		return new InlineSequence(method, commands, analysis.needsLocalFrame(), analysis.usesMyself());
	}

	/**
	 * Returns true only for true literal/unit constants that can be folded safely without skipping operator error
	 * checks (e.g. {@code 1/0}, {@code sqrt(-1)}, {@code ln(0)}) or evaluating scope-dependent {@code const: true}
	 * global/agent variables (whose {@code getConstValue()} evaluates with a {@code null} scope).
	 */
	static boolean isSafeCompileTimeConst(final IExpression<?> expr) {
		return expr != null && expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>);
	}

	/**
	 * Compiles a standalone GAML expression (e.g. {@code update:} or {@code when:}) into a hidden class implementing
	 * {@link ICompiledExpression}, or returns {@code null} when compiling would not improve on direct evaluation.
	 */
	public static ICompiledExpression compileExpression(final IExpression<?> expr, final IClass ownerClass,
			final IClass modelSpecies) {
		if (expr == null || isSafeCompileTimeConst(expr) || !BytecodeRuntime.isEnabled(ownerClass, modelSpecies))
			return null;
		// Only worth compiling compound operators, slotted/dot variables, action calls, or list/map literals.
		if (!(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>) && !(expr instanceof IExpression.List)
				&& !(expr instanceof IExpression.Map) && !(expr instanceof IExpression.ActionCall))
			return null;
		try {
			if (ownerClass != null) { ownerClass.getAttributeLayout(); }
			if (modelSpecies != null) { modelSpecies.getAttributeLayout(); }
			final Analysis emptyAnalysis = new Analysis(Map.of(), java.util.Set.of(), java.util.Set.of(), false, false,
					true, false, Map.of());
			final Emitter emitter = new Emitter(emptyAnalysis, ownerClass, modelSpecies);
			emitter.rootCompiledExpr = expr;
			final String internalName = PKG_INTERNAL + "GamlExpr$" + CLASS_COUNTER.incrementAndGet();
			final ClassDesc classDesc = ClassDesc.ofInternalName(internalName);
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, classDesc, CD_Object);

			final int exprTypeId = expr.getGamlType() != null ? expr.getGamlType().id() : IType.NONE;
			final JvmKind inferred = emitter.inferExprKind(expr);
			final JvmKind primRet;
			if (emitter.isGuaranteedNonNull(expr)) {
				if (exprTypeId == IType.FLOAT && (inferred == JvmKind.DOUBLE || inferred == JvmKind.INT)) {
					primRet = JvmKind.DOUBLE;
				} else if (exprTypeId == IType.INT && inferred == JvmKind.INT) {
					primRet = JvmKind.INT;
				} else if (exprTypeId == IType.BOOL && inferred == JvmKind.BOOL) {
					primRet = JvmKind.BOOL;
				} else {
					primRet = JvmKind.REF;
				}
			} else {
				primRet = JvmKind.REF;
			}

			final byte[] bytes = classFile.build(classDesc, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withInterfaceSymbols(CD_COMPILED_EXPR);
				clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
					cb.return_();
				});
				if (primRet == JvmKind.DOUBLE) {
					clb.withMethodBody("evalDouble", MTD_EVAL_DOUBLE, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> {
								emitter.emitRootExprAs(cb, expr, JvmKind.DOUBLE);
								cb.dreturn();
							});
					clb.withMethodBody("eval", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						cb.aload(0);
						cb.aload(1);
						cb.aload(2);
						cb.invokevirtual(classDesc, "evalDouble", MTD_EVAL_DOUBLE);
						cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
						cb.areturn();
					});
				} else if (primRet == JvmKind.INT) {
					clb.withMethodBody("evalInt", MTD_EVAL_INT, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						emitter.emitRootExprAs(cb, expr, JvmKind.INT);
						cb.ireturn();
					});
					clb.withMethodBody("eval", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						cb.aload(0);
						cb.aload(1);
						cb.aload(2);
						cb.invokevirtual(classDesc, "evalInt", MTD_EVAL_INT);
						cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
						cb.areturn();
					});
				} else if (primRet == JvmKind.BOOL) {
					clb.withMethodBody("evalBool", MTD_EVAL_BOOL, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						emitter.emitRootExprAs(cb, expr, JvmKind.BOOL);
						cb.ireturn();
					});
					clb.withMethodBody("eval", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						cb.aload(0);
						cb.aload(1);
						cb.aload(2);
						cb.invokevirtual(classDesc, "evalBool", MTD_EVAL_BOOL);
						cb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
						cb.areturn();
					});
				} else {
					clb.withMethodBody("eval", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
						emitter.emitRootExprAs(cb, expr, JvmKind.REF);
						cb.areturn();
					});
				}
				if (!emitter.exprUsesScopeAgent) {
					clb.withMethodBody("needsScopePush", MTD_NEEDS_PUSH, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
							cb -> {
								cb.iconst_0();
								cb.ireturn();
							});
				}
			});
			// If the root expression itself fell back to IExpression.value(scope), do not wrap it in a
			// ICompiledExpression (avoids useless indirection and prevents any re-entrancy with AbstractExpression).
			if (emitter.rootExprFellBack) return null;

			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("Bytecode expression verification failed: " + errors.get(0));
					return null;
				}
			}

			final MethodHandles.Lookup hidden =
					LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(emitter.classData), true);
			return (ICompiledExpression) hidden.lookupClass().getDeclaredConstructor().newInstance();
		} catch (final Throwable t) {
			DEBUG.ERR("Bytecode expression compilation skipped: " + t.getMessage());
			return null;
		}
	}

	/** Pre-compiled transition metadata for Stage 6B fused FSM batch stepping. */
	private record CompiledFsmTransition(IStatement transStmt, ICompiledStatement compiledBody, boolean needsFrame,
			boolean hasCommands, String targetName, IExpression<?> whenExpr, boolean validTarget) {}

	/** Pre-compiled state metadata for Stage 6B fused FSM batch stepping. */
	private record CompiledFsmState(String name, IStatement stateStmt, boolean fallbackWholeState,
			IStatement enterStmt, ICompiledStatement compiledEnter, boolean enterNeedsFrame, boolean enterHasCommands,
			ICompiledStatement compiledBody, boolean bodyNeedsFrame, boolean bodyHasCommands, IStatement exitStmt,
			ICompiledStatement compiledExit, boolean exitNeedsFrame, boolean exitHasCommands,
			CompiledFsmTransition[] transitions) {}

	/**
	 * Compiles a Stage 4B fused whole-species batch step ({@link ICompiledSpeciesStep}) that executes all
	 * {@code updatableVars} (with inline unboxed min/max clamping and direct slot writes) and plain
	 * {@code ReflexArchitecture} reflexes (with unboxed {@code when:} guards) in a single compiled JVM loop.
	 */
	public static ICompiledSpeciesStep compileSpeciesStep(final ISpecies species, final IClass modelSpecies,
			final IVariable[] updatableVars, final IStatement[] reflexes) {
		return compileSpeciesStepInternal(species, modelSpecies, updatableVars, reflexes, null);
	}

	/**
	 * Roadmap #11: Compiles a Structure-of-Arrays (SoA) batch step for a {@code grid} species.
	 *
	 * <p>
	 * Hoists all accessed {@link IGridColumnStorage} primitive/reference column arrays, {@code grid_value[]},
	 * {@code supportImagePixels[]}, and {@code numCols} once outside the cell loop, inlines frameless grid reflexes
	 * directly over the columns, skips per-cell {@code scope.push}/{@code pop} and {@code agents[i]} dereferences when
	 * updates/reflexes are pure, and dispatches pure numeric {@code update:} variables to JDK 25 {@link GridVectorKernel}
	 * SIMD passes. Transparently delegates to the regular compiled species step if runtime preconditions (dense living
	 * SoA grid) do not hold (e.g., custom {@code schedules:} subset, clipped grid, or dead cells).
	 * </p>
	 */
	public static ICompiledSpeciesStep compileSoaGridStep(final ISpecies species, final IClass modelSpecies,
			final IVariable[] updatableVars, final IStatement[] reflexes) {
		if (species == null || !species.isGrid() || !BytecodeRuntime.isEnabled(species, modelSpecies)) return null;
		final IVariable[] vars = updatableVars == null ? new IVariable[0] : updatableVars;
		final IStatement[] refs = reflexes == null ? new IStatement[0] : reflexes;
		if (vars.length == 0 && refs.length == 0) return null;
		for (final IStatement r : refs) {
			if (r == null || !IKeyword.REFLEX.equals(r.getKeyword()) || !(r instanceof AbstractStatementSequence))
				return null;
		}
		try {
			final AttributeLayout layout = species.getAttributeLayout();
			if (modelSpecies != null) { modelSpecies.getAttributeLayout(); }

			final ICompiledSpeciesStep fallbackStep =
					compileSpeciesStepInternal(species, modelSpecies, vars, refs, null);
			if (fallbackStep == null) return null;

			final SoaScan scan = SoaScan.analyze(species, modelSpecies, layout, vars, refs);
			final ICompiledStatement[] compiledReflexes = compileReflexBodies(species, modelSpecies, refs);

			final Analysis emptyAnalysis = new Analysis(Map.of(), Set.of(), Set.of(), false, false, true, false,
					Map.of());
			final Emitter emitter = new Emitter(emptyAnalysis, species, modelSpecies, 1, 5, 6, 7);
			final String internalName = PKG_INTERNAL + "GamlSoaGridStep$" + CLASS_COUNTER.incrementAndGet();
			final ClassDesc classDesc = ClassDesc.ofInternalName(internalName);
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, classDesc, CD_Object);

			final byte[] bytes = classFile.build(classDesc, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withInterfaceSymbols(CD_COMPILED_STEP);
				clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
					cb.return_();
				});
				clb.withMethodBody("stepBatch", MTD_STEP_BATCH, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
					cb.aload(0);
					cb.aload(1);
					cb.aload(2);
					cb.iconst_0();
					cb.iload(3);
					cb.invokevirtual(classDesc, "stepBatch", MTD_STEP_BATCH_RANGE);
					cb.ireturn();
				});
				clb.withMethodBody("stepBatch", MTD_STEP_BATCH_RANGE, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL,
						cb -> emitter.emitSoaGridStepBatch(cb, species, layout, vars, refs, compiledReflexes, scan,
								fallbackStep));
			});

			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("SoA grid step bytecode verification failed for " + species.getName() + ": "
							+ errors.get(0));
					return fallbackStep;
				}
			}

			final MethodHandles.Lookup hidden =
					LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(emitter.classData), true);
			return (ICompiledSpeciesStep) hidden.lookupClass().getDeclaredConstructor().newInstance();
		} catch (final Throwable t) {
			DEBUG.ERR("SoA grid step compilation skipped for " + species.getName() + ": " + t.getMessage());
			return null;
		}
	}

	/** A single unit of work inside a coalesced zero-push scalar SoA pass. */
	private sealed interface SoaScalarWork {
		record VarUpdate(IVariable var, IExpression<?> updateExpr) implements SoaScalarWork {}
		record FullReflex(AbstractStatementSequence reflex, Analysis analysis) implements SoaScalarWork {}
		record GuardedStmts(IExpression<?> whenExpr, IStatement[] stmts, Analysis analysis) implements SoaScalarWork {}
		record IfElseSetFallback(IExpression<?> whenExpr, IExpression<?> condExpr, IStatement thenSet,
				IStatement elseSet, Analysis analysis) implements SoaScalarWork {}
	}

	/** Ordered execution phase over all 0..count-1 cells when cells are mutually independent. */
	private sealed interface SoaPhase {
		record SimdPhase(GridVectorKernel kernel, SoaScalarWork fallback) implements SoaPhase {}
		record ScalarPhase(List<SoaScalarWork> items) implements SoaPhase {}
	}

	/** Compile-time analysis of a grid species' updatable vars and reflexes for SoA & SIMD lowering. */
	private static final class SoaScan {
		final BitSet usedInt = new BitSet();
		final BitSet usedDouble = new BitSet();
		final BitSet usedBool = new BitSet();
		final BitSet usedObj = new BitSet();
		long accessedBits0;
		boolean hasExtraBits;
		boolean usesGridValue;
		boolean usesColorPixels;
		boolean usesGridCoords;
		boolean needsScopePush;
		boolean hasCrossCellAccess;
		final boolean[] inlineReflex;
		final Analysis[] reflexAnalyses;
		List<SoaPhase> phases;

		private SoaScan(final int refCount) {
			this.inlineReflex = new boolean[refCount];
			this.reflexAnalyses = new Analysis[refCount];
		}

		static SoaScan analyze(final ISpecies species, final IClass modelSpecies, final AttributeLayout layout,
				final IVariable[] vars, final IStatement[] refs) {
			final SoaScan s = new SoaScan(refs.length);
			for (final IVariable v : vars) {
				if (v == null) { continue; }
				final IExpression<?> ue = v.getUpdateExpression();
				if (ue == null) { continue; }
				s.scanUpdateTarget(v);
				s.scanExpr(ue, species, modelSpecies);
				if (v.isInlineClampedSlotWritable() || IKeyword.GRID_VALUE.equals(v.getName())) {
					if (v.getMinExpression() != null) { s.scanExpr(v.getMinExpression(), species, modelSpecies); }
					if (v.getMaxExpression() != null) { s.scanExpr(v.getMaxExpression(), species, modelSpecies); }
				}
			}
			for (int ri = 0; ri < refs.length; ri++) {
				final AbstractStatementSequence seq = (AbstractStatementSequence) refs[ri];
				final IExpression<?> whenExpr = seq.getFacet(IKeyword.WHEN);
				if (whenExpr != null) { s.scanExpr(whenExpr, species, modelSpecies); }
				final Analysis ra = BlockAnalyzer.analyze(seq, Map.of(), species, modelSpecies);
				s.reflexAnalyses[ri] = ra;
				if (ra.hasCompilableWork() && !ra.needsLocalFrame() && !ra.usesMyself()
						&& !Emitter.calleeContainsUnsupportedInlineControl(seq.getCommands(), false)) {
					s.inlineReflex[ri] = true;
					s.scanStatements(seq.getCommands(), species, modelSpecies, ra);
				} else {
					s.needsScopePush = true;
					s.hasCrossCellAccess = true;
				}
			}
			// When every cell is mutually independent and needs no scope push, decompose updates and reflexes in
			// exact program order into JDK 25 DoubleVector SIMD phases and coalesced zero-push scalar SoA phases.
			if (!s.hasCrossCellAccess && !s.needsScopePush) {
				s.phases = s.buildPhases(species, modelSpecies, vars, refs);
			}
			return s;
		}

		private List<SoaPhase> buildPhases(final ISpecies species, final IClass modelSpecies, final IVariable[] vars,
				final IStatement[] refs) {
			final List<SoaPhase> out = new ArrayList<>();
			for (final IVariable v : vars) {
				if (v == null) { continue; }
				final IExpression<?> ue = v.getUpdateExpression();
				if (ue == null) { continue; }
				final GridVectorKernel k = GridVectorKernel.tryBuild(v, species, modelSpecies);
				final SoaScalarWork fb = new SoaScalarWork.VarUpdate(v, ue);
				if (k != null) {
					out.add(new SoaPhase.SimdPhase(k, fb));
				} else {
					appendScalar(out, fb);
				}
			}
			for (int ri = 0; ri < refs.length; ri++) {
				final AbstractStatementSequence seq = (AbstractStatementSequence) refs[ri];
				final Analysis ra = reflexAnalyses[ri];
				final IExpression<?> whenExpr = seq.getFacet(IKeyword.WHEN);
				final IStatement[] cmds = seq.getCommands();
				if (cmds == null || cmds.length == 0) { continue; }

				final boolean noLocals = ra.localKinds().isEmpty();
				final boolean invariantWhen =
						whenExpr == null || GridVectorKernel.isCellInvariantBoolExpr(whenExpr, modelSpecies);
				if (noLocals && invariantWhen) {
					final List<IStatement> pendingScalar = new ArrayList<>();
					for (final IStatement st : cmds) {
						if (st == null) { continue; }
						final List<SoaPhase.SimdPhase> simd =
								tryDecomposeStmtToSimd(st, whenExpr, ra, species, modelSpecies);
						if (simd != null && !simd.isEmpty()) {
							if (!pendingScalar.isEmpty()) {
								appendScalar(out, new SoaScalarWork.GuardedStmts(whenExpr,
										pendingScalar.toArray(new IStatement[0]), ra));
								pendingScalar.clear();
							}
							out.addAll(simd);
						} else {
							pendingScalar.add(st);
						}
					}
					if (!pendingScalar.isEmpty()) {
						appendScalar(out, new SoaScalarWork.GuardedStmts(whenExpr,
								pendingScalar.toArray(new IStatement[0]), ra));
					}
				} else if (noLocals) {
					// Per-cell when: guard: vectorize only when ALL statements decompose to SIMD and no kernel
					// before the last mutates a column read by whenExpr (preserving exact single-evaluation semantics).
					final List<SoaPhase.SimdPhase> allSimd = new ArrayList<>();
					boolean allOk = true;
					for (final IStatement st : cmds) {
						if (st == null) { continue; }
						final List<SoaPhase.SimdPhase> simd =
								tryDecomposeStmtToSimd(st, whenExpr, ra, species, modelSpecies);
						if (simd == null || simd.isEmpty()) {
							allOk = false;
							break;
						}
						allSimd.addAll(simd);
					}
					if (allOk && !allSimd.isEmpty()) {
						for (int i = 0; i < allSimd.size() - 1; i++) {
							if (allSimd.get(i).kernel().writesColumnReadBy(whenExpr, species)) {
								allOk = false;
								break;
							}
						}
					}
					if (allOk && !allSimd.isEmpty()) {
						out.addAll(allSimd);
					} else {
						appendScalar(out, new SoaScalarWork.FullReflex(seq, ra));
					}
				} else {
					appendScalar(out, new SoaScalarWork.FullReflex(seq, ra));
				}
			}
			return out;
		}

		private static void appendScalar(final List<SoaPhase> phases, final SoaScalarWork work) {
			if (!phases.isEmpty() && phases.get(phases.size() - 1) instanceof SoaPhase.ScalarPhase sp) {
				sp.items().add(work);
			} else {
				final List<SoaScalarWork> items = new ArrayList<>();
				items.add(work);
				phases.add(new SoaPhase.ScalarPhase(items));
			}
		}

		private static IVariable resolveDirectAgentSetTarget(final IStatement st, final ISpecies species) {
			if (st == null || !IKeyword.SET.equals(st.getKeyword())) return null;
			final IExpression<?> ne = st.getFacet(IKeyword.NAME);
			if (!(ne instanceof IVarExpression<?> target) || isDotVarAccess(target)
					|| target.getCategory() != IVarExpression.Category.AGENT)
				return null;
			return species.getVar(target.getName());
		}

		private static List<SoaPhase.SimdPhase> tryDecomposeStmtToSimd(final IStatement st,
				final IExpression<?> whenExpr, final Analysis ra, final ISpecies species, final IClass modelSpecies) {
			final String kw = st.getKeyword();
			if (IKeyword.SET.equals(kw)) {
				final IVariable targetVar = resolveDirectAgentSetTarget(st, species);
				final IExpression<?> valExpr = st.getFacet(IKeyword.VALUE);
				final GridVectorKernel k = GridVectorKernel.tryBuildAssignment(targetVar, valExpr, whenExpr, null, null,
						species, modelSpecies);
				if (k == null) return null;
				return List.of(new SoaPhase.SimdPhase(k,
						new SoaScalarWork.GuardedStmts(whenExpr, new IStatement[] { st }, ra)));
			}
			if (IKeyword.IF.equals(kw) && st instanceof AbstractStatementSequence ifSeq) {
				final IExpression<?> condExpr = st.getFacet(IKeyword.CONDITION);
				final IStatement[] thenCmds = ifSeq.getCommands();
				if (condExpr == null || thenCmds == null || thenCmds.length == 0) return null;
				final IStatement alt = BlockAnalyzer.findElseBranch(ifSeq);
				if (alt == null) {
					final List<SoaPhase.SimdPhase> res = new ArrayList<>(thenCmds.length);
					for (final IStatement ts : thenCmds) {
						final IVariable tv = resolveDirectAgentSetTarget(ts, species);
						final IExpression<?> val = ts == null ? null : ts.getFacet(IKeyword.VALUE);
						final GridVectorKernel k = GridVectorKernel.tryBuildAssignment(tv, val, whenExpr, condExpr,
								null, species, modelSpecies);
						if (k == null) return null;
						res.add(new SoaPhase.SimdPhase(k,
								new SoaScalarWork.IfElseSetFallback(whenExpr, condExpr, ts, null, ra)));
					}
					for (int i = 0; i < res.size() - 1; i++) {
						if (res.get(i).kernel().writesColumnReadBy(condExpr, species)) return null;
					}
					return res;
				}
				if (alt instanceof AbstractStatementSequence elseSeq) {
					final IStatement[] elseCmds = elseSeq.getCommands();
					if (elseCmds == null || elseCmds.length == 0) return null;
					final int paired = Math.min(thenCmds.length, elseCmds.length);
					final List<SoaPhase.SimdPhase> res = new ArrayList<>(Math.max(thenCmds.length, elseCmds.length));
					for (int i = 0; i < paired; i++) {
						final IStatement ts = thenCmds[i];
						final IStatement es = elseCmds[i];
						final IVariable tv = resolveDirectAgentSetTarget(ts, species);
						final IVariable ev = resolveDirectAgentSetTarget(es, species);
						if (tv == null || tv != ev) return null;
						final GridVectorKernel k = GridVectorKernel.tryBuildAssignment(tv, ts.getFacet(IKeyword.VALUE),
								whenExpr, condExpr, es.getFacet(IKeyword.VALUE), species, modelSpecies);
						if (k == null) return null;
						res.add(new SoaPhase.SimdPhase(k,
								new SoaScalarWork.IfElseSetFallback(whenExpr, condExpr, ts, es, ra)));
					}
					for (int i = paired; i < thenCmds.length; i++) {
						final IStatement ts = thenCmds[i];
						final IVariable tv = resolveDirectAgentSetTarget(ts, species);
						final GridVectorKernel k = GridVectorKernel.tryBuildAssignment(tv,
								ts == null ? null : ts.getFacet(IKeyword.VALUE), whenExpr, condExpr, false, null,
								species, modelSpecies);
						if (k == null) return null;
						res.add(new SoaPhase.SimdPhase(k,
								new SoaScalarWork.IfElseSetFallback(whenExpr, condExpr, ts, null, ra)));
					}
					for (int i = paired; i < elseCmds.length; i++) {
						final IStatement es = elseCmds[i];
						final IVariable ev = resolveDirectAgentSetTarget(es, species);
						final GridVectorKernel k = GridVectorKernel.tryBuildAssignment(ev,
								es == null ? null : es.getFacet(IKeyword.VALUE), whenExpr, condExpr, true, null,
								species, modelSpecies);
						if (k == null) return null;
						res.add(new SoaPhase.SimdPhase(k,
								new SoaScalarWork.IfElseSetFallback(whenExpr, condExpr, null, es, ra)));
					}
					for (int i = 0; i < res.size() - 1; i++) {
						if (res.get(i).kernel().writesColumnReadBy(condExpr, species)) return null;
					}
					return res;
				}
			}
			return null;
		}

		private void markSlot(final byte sk, final int idx, final int bit) {
			if (idx < 0 || sk == AttributeLayout.SLOT_NONE) return;
			switch (sk) {
				case AttributeLayout.SLOT_INT -> usedInt.set(idx);
				case AttributeLayout.SLOT_DOUBLE -> usedDouble.set(idx);
				case AttributeLayout.SLOT_BOOL -> usedBool.set(idx);
				case AttributeLayout.SLOT_OBJECT -> usedObj.set(idx);
				default -> {}
			}
			if (bit >= 0 && bit < 64) {
				accessedBits0 |= 1L << bit;
			} else if (bit >= 64) {
				hasExtraBits = true;
			}
		}

		private void scanUpdateTarget(final IVariable v) {
			final byte sk = v.getSlotKind();
			if ((v.isDirectSlotWritable() || v.isInlineClampedSlotWritable()) && sk != AttributeLayout.SLOT_NONE) {
				markSlot(sk, v.getSlotIndex(), v.getSlotBitIndex());
				return;
			}
			if (IKeyword.GRID_VALUE.equals(v.getName()) && !v.hasChangeListeners()) {
				usesGridValue = true;
				return;
			}
			if (IKeyword.COLOR.equals(v.getName()) && !v.hasChangeListeners()) {
				usesColorPixels = true;
				return;
			}
			needsScopePush = true;
			hasCrossCellAccess = true;
		}

		private void scanStatements(final IStatement[] cmds, final ISpecies species, final IClass modelSpecies,
				final Analysis ra) {
			if (cmds == null) return;
			for (final IStatement st : cmds) {
				if (st == null) { continue; }
				final String kw = st.getKeyword();
				if (kw == null) {
					needsScopePush = true;
					hasCrossCellAccess = true;
					continue;
				}
				switch (kw) {
					case IKeyword.LET -> {
						final IExpression<?> ve = st.getFacet(IKeyword.VALUE);
						if (ve != null) { scanExpr(ve, species, modelSpecies); }
					}
					case IKeyword.SET -> {
						final IExpression<?> ne = st.getFacet(IKeyword.NAME);
						final IExpression<?> ve = st.getFacet(IKeyword.VALUE);
						if (ve != null) { scanExpr(ve, species, modelSpecies); }
						if (ne instanceof IVarExpression<?> target) {
							if (isDotVarAccess(target)) {
								hasCrossCellAccess = true;
								scanExpr(target.getOwner(), species, modelSpecies);
							} else if (target.getCategory() == IVarExpression.Category.AGENT) {
								final IVariable ivar = species.getVar(target.getName());
								if (ivar != null
										&& (ivar.isDirectSlotWritable() || ivar.isInlineClampedSlotWritable())
										&& ivar.getSlotKind() != AttributeLayout.SLOT_NONE) {
									markSlot(ivar.getSlotKind(), ivar.getSlotIndex(), ivar.getSlotBitIndex());
									if (ivar.isInlineClampedSlotWritable()) {
										if (ivar.getMinExpression() != null) {
											scanExpr(ivar.getMinExpression(), species, modelSpecies);
										}
										if (ivar.getMaxExpression() != null) {
											scanExpr(ivar.getMaxExpression(), species, modelSpecies);
										}
									}
								} else if (ivar != null && IKeyword.GRID_VALUE.equals(target.getName())
										&& !ivar.hasChangeListeners()) {
									usesGridValue = true;
									if (ivar.getMinExpression() != null) {
										scanExpr(ivar.getMinExpression(), species, modelSpecies);
									}
									if (ivar.getMaxExpression() != null) {
										scanExpr(ivar.getMaxExpression(), species, modelSpecies);
									}
								} else if (ivar != null && IKeyword.COLOR.equals(target.getName())
										&& !ivar.hasChangeListeners()) {
									usesColorPixels = true;
								} else {
									needsScopePush = true;
									hasCrossCellAccess = true;
								}
							} else if (target.getCategory() == IVarExpression.Category.GLOBAL) {
								hasCrossCellAccess = true;
							}
						} else {
							needsScopePush = true;
							hasCrossCellAccess = true;
						}
					}
					case IKeyword.IF -> {
						if (st.getFacet(IKeyword.CONDITION) != null) {
							scanExpr(st.getFacet(IKeyword.CONDITION), species, modelSpecies);
						}
						if (st instanceof AbstractStatementSequence seq) {
							scanStatements(seq.getCommands(), species, modelSpecies, ra);
							final IStatement alt = BlockAnalyzer.findElseBranch(seq);
							if (alt instanceof AbstractStatementSequence altSeq) {
								scanStatements(altSeq.getCommands(), species, modelSpecies, ra);
							}
						}
					}
					case IKeyword.LOOP -> {
						for (final String fk : new String[] { IKeyword.TIMES, IKeyword.WHILE, IKeyword.FROM,
								IKeyword.TO, IKeyword.STEP, IKeyword.OVER }) {
							final IExpression<?> fe = st.getFacet(fk);
							if (fe != null) { scanExpr(fe, species, modelSpecies); }
						}
						if (st instanceof AbstractStatementSequence seq) {
							scanStatements(seq.getCommands(), species, modelSpecies, ra);
						}
					}
					case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> {
						hasCrossCellAccess = true;
						if (st instanceof AbstractContainerStatement acs) {
							if (acs.getContainerExpr() != null) { scanExpr(acs.getContainerExpr(), species, modelSpecies); }
							if (acs.getItemExpr() != null) { scanExpr(acs.getItemExpr(), species, modelSpecies); }
							if (acs.getIndexExpr() != null) { scanExpr(acs.getIndexExpr(), species, modelSpecies); }
						} else {
							needsScopePush = true;
						}
					}
					case IKeyword.DO -> {
						needsScopePush = true;
						hasCrossCellAccess = true;
					}
					case IKeyword.BREAK, IKeyword.CONTINUE -> {}
					default -> {
						needsScopePush = true;
						hasCrossCellAccess = true;
					}
				}
			}
		}

		private void scanExpr(final IExpression<?> expr, final ISpecies species, final IClass modelSpecies) {
			if (expr == null || isSafeCompileTimeConst(expr)) return;
			if (expr instanceof IVarExpression<?> ve) {
				if (ve.isEach()) return;
				if (isDotVarAccess(ve)) {
					hasCrossCellAccess = true;
					scanExpr(ve.getOwner(), species, modelSpecies);
					return;
				}
				final IVarExpression.Category cat = ve.getCategory();
				if (cat == IVarExpression.Category.TEMP) return;
				if (cat == IVarExpression.Category.GLOBAL) {
					final String gname = ve.getName();
					if (IKeyword.CYCLE.equals(gname) || "time".equals(gname) || IKeyword.STEP.equals(gname))
						return;
					final IVariable gv = modelSpecies == null ? null : modelSpecies.getVar(gname);
					if (gv == null || gv.getSlotKind() == AttributeLayout.SLOT_NONE) { needsScopePush = true; }
					return;
				}
				if (cat == IVarExpression.Category.AGENT) {
					final String vname = ve.getName();
					if (IKeyword.INDEX.equals(vname)) return;
					if (IKeyword.GRID_X.equals(vname) || IKeyword.GRID_Y.equals(vname)) {
						usesGridCoords = true;
						return;
					}
					if (IKeyword.GRID_VALUE.equals(vname)) {
						usesGridValue = true;
						return;
					}
					if (IKeyword.COLOR.equals(vname)) {
						usesColorPixels = true;
						return;
					}
					final IVariable ivar = species.getVar(vname);
					if (ivar != null && ivar.getDirectBuiltinKind() == AttributeDeclaration.DIRECT_NONE
							&& ivar.getSlotKind() != AttributeLayout.SLOT_NONE) {
						markSlot(ivar.getSlotKind(), ivar.getSlotIndex(), ivar.getSlotBitIndex());
						return;
					}
					needsScopePush = true;
					hasCrossCellAccess = true;
					return;
				}
				needsScopePush = true;
				hasCrossCellAccess = true;
				return;
			}
			if (expr instanceof IExpression.ActionCall ac) {
				needsScopePush = true;
				hasCrossCellAccess = true;
				if (!ac.isTargetCurrent() && ac.getTarget() != null) { scanExpr(ac.getTarget(), species, modelSpecies); }
				if (ac.getArgExprs() != null) {
					for (final IExpression<?> ae : ac.getArgExprs()) { scanExpr(ae, species, modelSpecies); }
				}
				return;
			}
			if (expr instanceof IExpression.List le) {
				if (le.getElements() != null) {
					for (final IExpression<?> e : le.getElements()) { scanExpr(e, species, modelSpecies); }
				}
				return;
			}
			if (expr instanceof IExpression.Map me) {
				if (me.getKeys() != null) {
					for (final IExpression<?> k : me.getKeys()) { scanExpr(k, species, modelSpecies); }
				}
				if (me.getValues() != null) {
					for (final IExpression<?> v : me.getValues()) { scanExpr(v, species, modelSpecies); }
				}
				return;
			}
			if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
					&& proto.getSignature() != null) {
				final int arity = proto.getSignature().size();
				if (proto.isIterator()) {
					hasCrossCellAccess = true;
					if (resolveIteratorKind(op, proto) == null && !isCompilableFoldOperator(op, proto)) {
						needsScopePush = true;
					}
				}
				// Operators with lazy operands (other than '?'/':'/'and'/'or' and compiled iterators) or no helper may
				// evaluate through scope.getAgent(), so preserve push/pop.
				final String opName = op.getName();
				if (proto.getHelper() == null && !"?".equals(opName) && !":".equals(opName) && !"and".equals(opName)
						&& !"or".equals(opName)) {
					needsScopePush = true;
					hasCrossCellAccess = true;
				}
				for (int i = 0; i < arity; i++) {
					try {
						scanExpr(op.arg(i), species, modelSpecies);
					} catch (final IndexOutOfBoundsException ignored) {
						break;
					}
				}
				return;
			}
			needsScopePush = true;
			hasCrossCellAccess = true;
		}
	}

	/**
	 * Emits the reflex or FSM batch entry point into the same hidden class that owns the agent fields.
	 * The caller must pass the returned constants as that class's hidden class data.
	 */
	public static List<Object> emitInlineSpeciesStep(final ClassBuilder builder, final ClassDesc agentClass,
			final ClassDesc agentBase, final ISpecies species, final IClass model, final IVariable[] vars,
			final IStatement[] reflexes, final IArchitecture.FsmSpec fsmSpec) {
		model.getAttributeLayout();
		final Analysis analysis = new Analysis(Map.of(), Set.of(), Set.of(), false, false, true, false, Map.of());
		final Emitter emitter = new Emitter(analysis, species, model, 0, 4, 5, 6);
		emitter.inlineAgentClass = agentClass;
		emitter.inlineAgentBase = agentBase;
		final ICompiledStatement[] compiledReflexes = compileReflexBodies(species, model, reflexes);
		final CompiledFsmState[] states = fsmSpec == null ? null : compileStates(species, model, fsmSpec);
		if (fsmSpec != null && states == null) throw new IllegalArgumentException("Invalid FSM state metadata");
		builder.withMethodBody("stepBatch", MTD_STEP_BATCH_RANGE, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
				cb -> emitter.emitSpeciesStepBatch(cb, species, vars, reflexes, compiledReflexes, states,
						states != null && hasStateListeners(species)));
		return List.copyOf(emitter.classData);
	}

	private static ICompiledStatement[] compileReflexBodies(final ISpecies species, final IClass model,
			final IStatement[] reflexes) {
		final ICompiledStatement[] compiled = new ICompiledStatement[reflexes.length];
		for (int i = 0; i < reflexes.length; i++) {
			final AbstractStatementSequence seq = (AbstractStatementSequence) reflexes[i];
			final ICompiledStatement body = seq.getOrCompileForOwner(species, model);
			// Stage 2 completeness: include both frameless and framed compiled reflexes (dispatched via
			// execReflexCompiled or execFramedCompiled, bypassing execFallback / ReflexStatement.executeOn).
			if (body != null) { compiled[i] = body; }
		}
		return compiled;
	}

	/**
	 * Compiles a Stage 6B fused whole-species FSM batch step ({@link ICompiledSpeciesStep}) that executes all
	 * {@code updatableVars}, any plain reflexes, and the agent's current FSM state ({@code enter}, body, inline
	 * {@code when:} transition guards, {@code exit}, and transition bodies) in a single compiled JVM loop.
	 */
	public static ICompiledSpeciesStep compileFsmSpeciesStep(final ISpecies species, final IClass modelSpecies,
			final IVariable[] updatableVars, final IArchitecture.FsmSpec fsmSpec) {
		if (fsmSpec == null || fsmSpec.states() == null || fsmSpec.states().length == 0) return null;
		return compileSpeciesStepInternal(species, modelSpecies, updatableVars, fsmSpec.reflexes(), fsmSpec);
	}

	private static ICompiledSpeciesStep compileSpeciesStepInternal(final ISpecies species, final IClass modelSpecies,
			final IVariable[] updatableVars, final IStatement[] reflexes, final IArchitecture.FsmSpec fsmSpec) {
		if (species == null || !BytecodeRuntime.isEnabled(species, modelSpecies)) return null;
		final IVariable[] vars = updatableVars == null ? new IVariable[0] : updatableVars;
		final IStatement[] refs = reflexes == null ? new IStatement[0] : reflexes;
		final boolean hasFsm = fsmSpec != null && fsmSpec.states() != null && fsmSpec.states().length > 0;
		if (vars.length == 0 && refs.length == 0 && !hasFsm) return null;
		for (final IStatement r : refs) {
			if (r == null || !IKeyword.REFLEX.equals(r.getKeyword()) || !(r instanceof AbstractStatementSequence))
				return null;
		}
		try {
			species.getAttributeLayout();
			if (modelSpecies != null) { modelSpecies.getAttributeLayout(); }

			// Pre-compile each reflex sequence so frameless reflexes can be dispatched directly via condy.
			final ICompiledStatement[] compiledReflexes = compileReflexBodies(species, modelSpecies, refs);

			final CompiledFsmState[] compiledStates = hasFsm ? compileStates(species, modelSpecies, fsmSpec) : null;
			if (hasFsm && compiledStates == null) return null;
			final boolean notifyStateListeners = hasFsm && hasStateListeners(species);
			return buildStandaloneStep(species, modelSpecies, vars, refs, compiledReflexes, compiledStates,
					notifyStateListeners);
		} catch (final Throwable t) {
			DEBUG.ERR("Species step compilation skipped for " + species.getName() + ": " + t.getMessage());
			return null;
		}
	}

	private static boolean hasStateListeners(final ISpecies species) {
		return species.getVar(IKeyword.STATE) instanceof AttributeDeclaration ad && ad.hasChangeListeners();
	}

	private static CompiledFsmState[] compileStates(final ISpecies species, final IClass modelSpecies,
			final IArchitecture.FsmSpec fsmSpec) {
		final IArchitecture.FsmStateSpec[] rawStates = fsmSpec.states();
		final Set<String> knownStates = new HashSet<>(rawStates.length * 2);
		for (final IArchitecture.FsmStateSpec st : rawStates) {
			if (st != null && st.name() != null) { knownStates.add(st.name()); }
		}
		final CompiledFsmState[] compiledStates = new CompiledFsmState[rawStates.length];
		for (int si = 0; si < rawStates.length; si++) {
			final IArchitecture.FsmStateSpec st = rawStates[si];
			if (st == null || st.name() == null || st.stateStmt() == null) return null;
			if (st.hasLocals() || !(st.stateStmt() instanceof AbstractStatementSequence stateSeq)) {
				compiledStates[si] = new CompiledFsmState(st.name(), st.stateStmt(), true, null, null, false,
						false, null, false, false, null, null, false, false, new CompiledFsmTransition[0]);
				continue;
			}
			final IStatement[] bodyCmds = stateSeq.getCommands();
			final boolean bodyHasCmds = bodyCmds != null && bodyCmds.length > 0;
			final ICompiledStatement compiledBody =
					bodyHasCmds ? stateSeq.getOrCompileForOwner(species, modelSpecies) : null;
			if (bodyHasCmds && compiledBody == null) {
				// Body has zero compilable statements: delegate whole state to FsmStateStatement.
				compiledStates[si] = new CompiledFsmState(st.name(), st.stateStmt(), true, null, null, false,
						false, null, false, false, null, null, false, false, new CompiledFsmTransition[0]);
				continue;
			}
			final boolean bodyNeedsFrame = bodyHasCmds && stateSeq.isCompiledNeedsFrame();

			ICompiledStatement compiledEnter = null;
			boolean enterNeedsFrame = false;
			boolean enterHasCmds = false;
			if (st.enterStmt() instanceof AbstractStatementSequence enterSeq) {
				final IStatement[] ec = enterSeq.getCommands();
				enterHasCmds = ec != null && ec.length > 0;
				if (enterHasCmds) {
					compiledEnter = enterSeq.getOrCompileForOwner(species, modelSpecies);
					enterNeedsFrame = enterSeq.isCompiledNeedsFrame();
				}
			} else if (st.enterStmt() != null) {
				enterHasCmds = true;
			}

			ICompiledStatement compiledExit = null;
			boolean exitNeedsFrame = false;
			boolean exitHasCmds = false;
			if (st.exitStmt() instanceof AbstractStatementSequence exitSeq) {
				final IStatement[] xc = exitSeq.getCommands();
				exitHasCmds = xc != null && xc.length > 0;
				if (exitHasCmds) {
					compiledExit = exitSeq.getOrCompileForOwner(species, modelSpecies);
					exitNeedsFrame = exitSeq.isCompiledNeedsFrame();
				}
			} else if (st.exitStmt() != null) {
				exitHasCmds = true;
			}

			final IStatement[] rawTrans = st.transitions();
			final int tc = rawTrans == null ? 0 : rawTrans.length;
			final CompiledFsmTransition[] cTrans = new CompiledFsmTransition[tc];
			for (int ti = 0; ti < tc; ti++) {
				final IStatement ts = rawTrans[ti];
				ICompiledStatement ctBody = null;
				boolean tNeedsFrame = false;
				boolean tHasCmds = false;
				if (ts instanceof AbstractStatementSequence tSeq) {
					final IStatement[] cmds = tSeq.getCommands();
					tHasCmds = cmds != null && cmds.length > 0;
					if (tHasCmds) {
						ctBody = tSeq.getOrCompileForOwner(species, modelSpecies);
						tNeedsFrame = tSeq.isCompiledNeedsFrame();
					}
				} else if (ts != null) {
					tHasCmds = true;
				}
				final String targetName = st.transitionTargets()[ti];
				final IExpression<?> whenExpr = st.transitionWhens()[ti];
				cTrans[ti] = new CompiledFsmTransition(ts, ctBody, tNeedsFrame, tHasCmds, targetName, whenExpr,
						targetName != null && knownStates.contains(targetName));
			}
			compiledStates[si] = new CompiledFsmState(st.name(), st.stateStmt(), false, st.enterStmt(),
					compiledEnter, enterNeedsFrame, enterHasCmds, compiledBody, bodyNeedsFrame, bodyHasCmds,
					st.exitStmt(), compiledExit, exitNeedsFrame, exitHasCmds, cTrans);
		}
		return compiledStates;
	}

	private static ICompiledSpeciesStep buildStandaloneStep(final ISpecies species, final IClass modelSpecies,
			final IVariable[] vars, final IStatement[] refs, final ICompiledStatement[] compiledReflexes,
			final CompiledFsmState[] compiledStates, final boolean notifyStateListeners) throws ReflectiveOperationException {
		final Analysis emptyAnalysis = new Analysis(Map.of(), java.util.Set.of(), java.util.Set.of(), false, false,
				true, false, Map.of());
		final Emitter emitter = new Emitter(emptyAnalysis, species, modelSpecies, 1, 5, 6, 7);
		final String internalName = PKG_INTERNAL + "GamlStep$" + CLASS_COUNTER.incrementAndGet();
		final ClassDesc classDesc = ClassDesc.ofInternalName(internalName);
		final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, classDesc, CD_Object);

		final byte[] bytes = classFile.build(classDesc, clb -> {
			clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
			clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
			clb.withInterfaceSymbols(CD_COMPILED_STEP);
			clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
				cb.aload(0);
				cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
				cb.return_();
			});
			clb.withMethodBody("stepBatch", MTD_STEP_BATCH, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
				cb.aload(0);
				cb.aload(1);
				cb.aload(2);
				cb.iconst_0();
				cb.iload(3);
				cb.invokevirtual(classDesc, "stepBatch", MTD_STEP_BATCH_RANGE);
				cb.ireturn();
			});
			clb.withMethodBody("stepBatch", MTD_STEP_BATCH_RANGE, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
				emitter.emitSpeciesStepBatch(cb, species, vars, refs, compiledReflexes, compiledStates,
						notifyStateListeners);
			});
		});

		if (BytecodeRuntime.isVerifyEnabled()) {
			final List<VerifyError> errors = classFile.verify(bytes);
			if (!errors.isEmpty()) {
				DEBUG.ERR("Species step bytecode verification failed for " + species.getName() + ": "
						+ errors.get(0));
				return null;
			}
		}

		final MethodHandles.Lookup hidden =
				LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(emitter.classData), true);
		return (ICompiledSpeciesStep) hidden.lookupClass().getDeclaredConstructor().newInstance();
	}

	/** Binds ordered global update descriptors and reflexes, never a simulation or its populations. */
	public static ICompiledWorldStep compileWorldStep(final IModelSpecies model, final IStatement[] reflexes,
			final IVariable[] updates) {
		if (!BytecodeRuntime.isEnabled(model) || reflexes == null) return null;
		for (final IStatement reflex : reflexes) {
			if (reflex == null || !IKeyword.REFLEX.equals(reflex.getKeyword())) return null;
		}
		try {
			final ClassDesc name = ClassDesc.ofInternalName(PKG_INTERNAL + "GamlWorld$" + CLASS_COUNTER.incrementAndGet());
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, name, CD_Object);
			final ClassDesc population = ClassDesc.of(IPopulation.class.getName());
			final List<Object> bindings = new ArrayList<>();
			bindings.addAll(List.of(reflexes));
			bindings.addAll(List.of(updates));
			final int modelBindingIdx = bindings.size();
			bindings.add(model);

			// Pre-compile world reflexes (both frameless and framed) and their when: guards so GamlWorld.executeOn
			// dispatches directly via execWorldReflexCompiled instead of falling through execFallback.
			final ICompiledStatement[] compiledReflexes = new ICompiledStatement[reflexes.length];
			final ICompiledExpression[] compiledWhens = new ICompiledExpression[reflexes.length];
			final IExpression<?>[] whenExprs = new IExpression<?>[reflexes.length];
			final boolean[] needsFrames = new boolean[reflexes.length];
			final int[] compBodyIdx = new int[reflexes.length];
			final int[] compWhenIdx = new int[reflexes.length];
			final int[] whenExprIdx = new int[reflexes.length];
			boolean anyCompiledReflex = false;
			for (int i = 0; i < reflexes.length; i++) {
				compBodyIdx[i] = -1;
				compWhenIdx[i] = -1;
				whenExprIdx[i] = -1;
				if (reflexes[i] instanceof AbstractStatementSequence seq) {
					final ICompiledStatement body = seq.getOrCompileForOwner(model, model);
					if (body != null) {
						anyCompiledReflex = true;
						compiledReflexes[i] = body;
						needsFrames[i] = seq.isCompiledNeedsFrame();
						compBodyIdx[i] = bindings.size();
						bindings.add(body);
						final IExpression<?> w = seq.getFacet(IKeyword.WHEN);
						if (w != null) {
							whenExprs[i] = w;
							whenExprIdx[i] = bindings.size();
							bindings.add(w);
							final ICompiledExpression cw = compileExpression(w, model, model);
							if (cw != null) {
								compiledWhens[i] = cw;
								compWhenIdx[i] = bindings.size();
								bindings.add(cw);
							}
						}
					}
				}
			}
			final boolean emitFastWorldReflexes = anyCompiledReflex;
			final byte[] bytes = classFile.build(name, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
				clb.withInterfaceSymbols(ClassDesc.of(ICompiledWorldStep.class.getName()));
				clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
					cb.return_();
				});
				clb.withMethodBody("executeOn", MTD_EXPR_VALUE, ClassFile.ACC_PUBLIC, cb -> {
					if (!emitFastWorldReflexes) {
						emitReflexDispatch(cb, reflexes.length);
						return;
					}
					final int scopeSlot = 1, previous = 2, current = 3, selfSlot = 4;
					final Label slowDispatch = cb.newLabel();
					final Label done = cb.newLabel();
					cb.aload(scopeSlot);
					cb.invokeinterface(CD_ISCOPE, "getCurrentObjectOrAgent", MTD_SCOPE_CUR_OBJ);
					cb.astore(selfSlot);
					cb.aload(scopeSlot);
					cb.aload(selfSlot);
					cb.invokestatic(CD_RUNTIME, "canExecWorldCompiled", MTD_CAN_EXEC_WORLD);
					cb.ifeq(slowDispatch);
					cb.aconst_null();
					cb.astore(previous);
					for (int i = 0; i < reflexes.length; i++) {
						if (compBodyIdx[i] >= 0) {
							cb.aload(scopeSlot);
							cb.aload(selfSlot);
							if (compWhenIdx[i] >= 0) {
								cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_COMPILED_EXPR,
										compWhenIdx[i]));
							} else {
								cb.aconst_null();
							}
							if (whenExprIdx[i] >= 0) {
								cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_IEXPR, whenExprIdx[i]));
							} else {
								cb.aconst_null();
							}
							cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_COMPILED_STMT,
									compBodyIdx[i]));
							cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ISTMT, i));
							if (needsFrames[i]) { cb.iconst_1(); } else { cb.iconst_0(); }
							cb.invokestatic(CD_RUNTIME, "execWorldReflexCompiled", MTD_EXEC_WORLD_REFLEX);
						} else {
							cb.aload(scopeSlot);
							cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ISTMT, i));
							cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
						}
						cb.astore(current);
						cb.aload(current);
						cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
						cb.ifne(done);
						cb.aload(current);
						cb.astore(previous);
					}
					cb.labelBinding(done);
					cb.aload(previous);
					cb.areturn();
					cb.labelBinding(slowDispatch);
					emitReflexDispatch(cb, reflexes.length);
				});
				clb.withMethodBody("updateGlobals", MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IAGENT),
						ClassFile.ACC_PUBLIC, cb -> {
							final Label done = cb.newLabel();
							final MethodTypeDesc mtdUpdateGlobalSlot = MethodTypeDesc.of(CD_void, CD_ISCOPE, CD_IAGENT,
									CD_ICLASS, CD_IVARIABLE, CD_int, CD_int, CD_int);
							for (int i = 0; i < updates.length; i++) {
								final IVariable v = updates[i];
								final byte sk = v.getSlotKind();
								final boolean directSlot = v.isDirectSlotWritable() && v.getSlotIndex() >= 0
										&& v.getSlotBitIndex() >= 0 && (sk == AttributeLayout.SLOT_INT
												|| sk == AttributeLayout.SLOT_DOUBLE || sk == AttributeLayout.SLOT_BOOL
												|| sk == AttributeLayout.SLOT_OBJECT);
								if (directSlot) {
									cb.aload(1);
									cb.aload(2);
									cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ICLASS,
											modelBindingIdx));
									cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_IVARIABLE,
											reflexes.length + i));
									cb.loadConstant(v.getSlotIndex());
									cb.loadConstant(v.getSlotBitIndex());
									cb.loadConstant((int) sk);
									cb.invokestatic(CD_RUNTIME, "updateGlobalSlot", mtdUpdateGlobalSlot);
								} else {
									cb.aload(1);
									cb.aload(2);
									cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_IVARIABLE,
											reflexes.length + i));
									cb.invokestatic(CD_RUNTIME, "updateGlobal", MethodTypeDesc.of(CD_void, CD_ISCOPE,
											CD_IAGENT, CD_IVARIABLE));
								}
								cb.aload(2);
								cb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
								cb.ifne(done);
								cb.aload(1);
								cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
								cb.ifne(done);
							}
							cb.labelBinding(done);
							cb.aload(1);
							cb.aconst_null();
							cb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
							cb.return_();
						});
				clb.withMethodBody("stepPopulations", MethodTypeDesc.of(CD_boolean, CD_ISCOPE, population.arrayType()),
						ClassFile.ACC_PUBLIC, cb -> emitPopulationDispatch(cb, population));
			});
			if (BytecodeRuntime.isVerifyEnabled()) {
				final List<VerifyError> errors = classFile.verify(bytes);
				if (!errors.isEmpty()) {
					DEBUG.ERR("World step verification failed for " + model.getName() + ": " + errors.getFirst());
					return null;
				}
			}
			final MethodHandles.Lookup hidden =
					LOOKUP.defineHiddenClassWithClassData(bytes, List.copyOf(bindings), true);
			return (ICompiledWorldStep) hidden.lookupClass().getDeclaredConstructor().newInstance();
		} catch (final ReflectiveOperationException | RuntimeException | LinkageError e) {
			DEBUG.ERR("World step compilation skipped for " + model.getName() + ": " + e);
			return null;
		}
	}

	private static void emitPopulationDispatch(final CodeBuilder cb, final ClassDesc population) {
		final ClassDesc result = ClassDesc.of(IExecutionResult.class.getName());
		final Label loop = cb.newLabel(), next = cb.newLabel(), done = cb.newLabel();
		cb.iconst_0();
		cb.istore(3);
		cb.labelBinding(loop);
		cb.iload(3);
		cb.aload(2);
		cb.arraylength();
		cb.if_icmpge(done);
		cb.aload(2);
		cb.iload(3);
		cb.aaload();
		cb.astore(4);
		cb.aload(4);
		cb.invokeinterface(population, "needsAutomaticStep", MTD_SCOPE_BOOL);
		cb.ifeq(next);
		// scope.step retains interruption handling, population hooks and the live parallel/schedule policy.
		cb.aload(1);
		cb.aload(4);
		cb.invokeinterface(CD_ISCOPE, "step", MethodTypeDesc.of(result, ClassDesc.of(IStepable.class.getName())));
		cb.invokeinterface(result, "passed", MTD_SCOPE_BOOL);
		cb.ifne(next);
		cb.iconst_0();
		cb.ireturn();
		cb.labelBinding(next);
		cb.iinc(3, 1);
		cb.goto_(loop);
		cb.labelBinding(done);
		cb.iconst_1();
		cb.ireturn();
	}

	/** Compile only the common reflex phase; callers retain task selection, plans, UI and worker ownership. */
	public static IExecutable compileReflexDispatch(final IStatement[] reflexes) {
		try {
			final ClassDesc name = ClassDesc.ofInternalName(PKG_INTERNAL + "GamlReflexes$" + CLASS_COUNTER.incrementAndGet());
			final ClassFile classFile = BytecodeRuntime.classFileFor(LOOKUP, name, CD_Object);
			final byte[] bytes = classFile.build(name, clb -> {
				clb.withVersion(ClassFile.JAVA_21_VERSION, 0);
				clb.withFlags(ClassFile.ACC_FINAL);
				clb.withInterfaceSymbols(ClassDesc.of(IExecutable.class.getName()));
				clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
					cb.aload(0);
					cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
					cb.return_();
				});
				clb.withMethodBody("executeOn", MTD_EXPR_VALUE, ClassFile.ACC_PUBLIC,
						cb -> emitReflexDispatch(cb, reflexes.length));
			});
			if (BytecodeRuntime.isVerifyEnabled()) {
				final var errors = classFile.verify(bytes);
				if (!errors.isEmpty()) throw errors.getFirst();
			}
			final var lookup = LOOKUP.defineHiddenClassWithClassData(bytes, List.of(reflexes), true);
			return (IExecutable) lookup.lookupClass().getDeclaredConstructor().newInstance();
		} catch (final ReflectiveOperationException | LinkageError | RuntimeException failure) {
			DEBUG.ERR("Reflex dispatch compilation skipped: " + failure);
			return null;
		}
	}

	private static void emitReflexDispatch(final CodeBuilder cb, final int count) {
		final int scopeSlot = 1, previous = 2, current = 3;
		final Label done = cb.newLabel();
		cb.aconst_null();
		cb.astore(previous);
		for (int i = 0; i < count; i++) {
			cb.aload(scopeSlot);
			cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ISTMT, i));
			cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
			cb.astore(current);
			cb.aload(current);
			cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
			cb.ifne(done);
			cb.aload(current);
			cb.astore(previous);
		}
		cb.labelBinding(done);
		cb.aload(previous);
		cb.areturn();
	}

	/**
	 * Eagerly pre-compiles an entire GAML model's attribute layouts, {@code update:}/{@code function:} expressions,
	 * user actions (both statement sequences and Stage 3 direct actions), behaviors ({@code reflex}, {@code init},
	 * {@code abort}), and {@code aspect} bodies into JVM bytecode. Respects {@code @no_compilation} and
	 * {@code -Dgama.bytecode=false}.
	 */
	public static void precompileModel(final IModelSpecies model) {
		if (model == null || !BytecodeRuntime.isEnabled(model)) return;
		// Nested and inherited species can be reached both from the tree and the model's flat index.
		final Set<ISpecies> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		precompileSpeciesTree(model, model, visited);
		for (final ISpecies sp : model.getAllSpecies().values()) {
			precompileSpeciesTree(sp, model, visited);
		}
	}

	private static void precompileSpeciesTree(final ISpecies species, final IModelSpecies model,
			final Set<ISpecies> visited) {
		if (species == null || !visited.add(species) || !BytecodeRuntime.isEnabled(species, model)) return;
		precompileClassMembers(species, model);
		for (final IStatement behavior : species.getBehaviors()) {
			if (behavior instanceof AbstractStatementSequence seq) {
				seq.getOrCompileForOwner(species, model);
			}
			precompileStatementTree(behavior, species, model);
		}
		for (final Object aspect : species.getAspects()) {
			if (aspect instanceof AbstractStatementSequence seq) {
				seq.getOrCompileForOwner(species, model);
			}
			if (aspect instanceof IStatement stmt) { precompileStatementTree(stmt, species, model); }
		}
		for (final ISpecies micro : species.getMicroSpecies()) {
			precompileSpeciesTree(micro, model, visited);
		}
	}

	private static void precompileClassMembers(final IClass owner, final IModelSpecies model) {
		if (owner == null || !BytecodeRuntime.isEnabled(owner, model)) return;
		owner.getAttributeLayout();
		for (final IVariable v : owner.getVars()) {
			if (v instanceof AttributeDeclaration ad) { ad.precompileExpressions(owner, model); }
		}
		for (final IStatement.Action act : owner.getActions()) {
			if (act instanceof ActionStatement as && !as.isSimulationContext()) {
				as.getOrCompileForOwner(owner, model);
				getOrCompileDirectAction(as, owner, model);
				precompileStatementTree(as, owner, model);
			}
		}
	}

	/**
	 * Stage 6A generic statement facet precompilation: recursively walks all statements inside a species's behaviors,
	 * actions, and aspects and pre-compiles every compound facet expression on non-inline statements (e.g. {@code draw},
	 * {@code write}, {@code save}, {@code create}, {@code highlight}, {@code transition}, and all plugin statements)
	 * so their {@link IExpression#value(IScope)} calls execute as compiled bytecode automatically.
	 */
	public static void precompileStatementTree(final IStatement stmt, final IClass ownerClass,
			final IClass modelSpecies) {
		if (stmt == null || !BytecodeRuntime.isEnabled(ownerClass, modelSpecies)) return;
		final String kw = stmt.getKeyword();
		if (!isInlineCompiledKeyword(kw)) { precompileStatementFacets(stmt, ownerClass, modelSpecies); }
		if (stmt instanceof IStatement.Ask ask && ask.getSequence() != null) {
			IClass remoteOwner = null;
			final IExpression<?> t = ask.getTarget();
			if (t != null && t.getGamlType() != null) {
				final IType<?> elemType = t.getGamlType().isContainer() ? t.getGamlType().getContentType()
						: t.getGamlType();
				remoteOwner = resolveSpeciesForType(elemType, ownerClass, modelSpecies);
			}
			precompileStatementTree(ask.getSequence(), remoteOwner, modelSpecies);
			return;
		}
		if (stmt instanceof IStatement.Switch sw) {
			final IStatement[] ms = sw.getMatchStatements();
			if (ms != null) {
				for (final IStatement m : ms) { precompileStatementTree(m, ownerClass, modelSpecies); }
			}
			if (sw.getDefaultStatement() != null) {
				precompileStatementTree(sw.getDefaultStatement(), ownerClass, modelSpecies);
			}
			return;
		}
		if (stmt instanceof AbstractStatementSequence seq) {
			for (final IStatement sub : seq.getSubStatements()) {
				if (sub != null && sub != stmt) { precompileStatementTree(sub, ownerClass, modelSpecies); }
			}
		}
	}

	private static boolean isInlineCompiledKeyword(final String kw) {
		if (kw == null) return false;
		return switch (kw) {
			case IKeyword.LET, IKeyword.SET, IKeyword.IF, IKeyword.ELSE, IKeyword.LOOP, IKeyword.BREAK,
					IKeyword.CONTINUE, IKeyword.RETURN, IKeyword.TRY, IKeyword.CATCH, IKeyword.SWITCH, IKeyword.MATCH,
					IKeyword.DEFAULT, IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE, IKeyword.DO, IKeyword.ASK ->
				true;
			default -> false;
		};
	}

	private static void precompileStatementFacets(final IStatement stmt, final IClass ownerClass,
			final IClass modelSpecies) {
		final IDescription desc = stmt.getDescription();
		if (desc == null) return;
		desc.visitFacets((name, expDesc) -> {
			if (expDesc != null) {
				final IExpression<?> exp = expDesc.getExpression();
				if (exp != null) { LoweringRules.precompile(exp, ownerClass, modelSpecies); }
			}
			return true;
		});
		if (desc instanceof IStatementDescription sd) {
			final Arguments passed = sd.getPassedArgs();
			if (passed != null) {
				passed.forEachFacet((name, expDesc) -> {
					if (expDesc != null) {
						final IExpression<?> exp = expDesc.getExpression();
						if (exp != null) { LoweringRules.precompile(exp, ownerClass, modelSpecies); }
					}
					return true;
				});
			}
		}
	}

	/** Per-compilation emitter state holding constant pool class-data entries and local variable slots. */
	private static final class Emitter {

		private record LocalSlot(int index, JvmKind kind, String fieldName) {
			LocalSlot(final int index, final JvmKind kind) {
				this(index, kind, null);
			}
		}

		private record LoopContext(Label continueLabel, Label breakLabel, IStatement framedLoopStmt,
				int branchFrameDepth) {}

		private record EachBinding(String name, int elemSlot, JvmKind kind) {}

		/** Maximum total (recursive) statements in a user-defined self action eligible for compile-time inlining. */
		private static final int MAX_INLINED_ACTION_STMTS = 12;
		/** Cap on total statements inlined into one caller method to stay well under HotSpot HugeMethodLimit (8000 B). */
		private static final int MAX_CALLER_INLINED_STMTS = 24;
		/** Maximum nested inlining depth to prevent code blow-up or mutual recursion. */
		private static final int MAX_INLINE_DEPTH = 2;
		private int inlinedStmtsCount = 0;

		private Analysis analysis;
		private IClass ownerClass;
		private final IClass modelSpecies;
		private final int SCOPE_SLOT;
		private int SELF_SLOT;
		/** True while inlining a {@code function:} attribute on a species- and liveness-verified {@link MinimalAgent}. */
		private boolean selfKnownMinimalAgent;
		/**
		 * Hoisted local slot holding {@code BytecodeRuntime.matchMinimalAgent(self, ownerClass)} (nullable
		 * {@link MinimalAgent}) in {@code GamlSeq}/{@code GamlAct} when {@link #inlineAgentClass} is null, avoiding
		 * repeated {@code getSpecies()} checks on every self slot read/write and self-action call.
		 */
		private int selfMinimalAgentSlot = -1;
		private int LAST_RESULT_SLOT;
		private final ActionStatement directAction;
		private final JvmKind actionReturnKind;
		private final boolean actionNeedsFrame;
		private final Set<String> paramLocalNames = new HashSet<>();
		private final List<Object> classData;
		private final Map<String, LocalSlot> jvmLocals = new HashMap<>();
		/** Local string variables promoted to a StringBuilder across an enclosing loop (varName -> sbSlot). */
		private final Map<String, Integer> activeStringBuilders = new HashMap<>();
		private final Deque<LoopContext> loopStack = new ArrayDeque<>();
		/** Active {@code if}/{@code else} branch frames pushed for {@code isolatedLocals}, popped in LIFO order. */
		private final Deque<IStatement> activeBranchFrames = new ArrayDeque<>();
		private final Deque<EachBinding> eachStack = new ArrayDeque<>();
		private final Set<ActionStatement> inliningActions = Collections.newSetFromMap(new IdentityHashMap<>());
		private final Set<AttributeDeclaration> inliningFunctions = Collections.newSetFromMap(new IdentityHashMap<>());
		private int inlineDepth;
		private Label inlineReturnLabel;
		private LocalSlot inlineReturnSlot;
		private int nextLocalSlot;
		private Label actionExitLabel;
		private int actionRetSlot = -1;
		// Huge-method chunk outlining state (active only when a generated action/sequence exceeds 6,500 B)
		private ClassDesc outlineClassDesc;
		private final Map<String, JvmKind> outlineLocalFields = new LinkedHashMap<>();
		private ClassBuilder outlineClassBuilder;
		private final Deque<Runnable> pendingOutlinedMethods = new ArrayDeque<>();
		private int chunkCounter;
		private boolean inOutlinedMethod;
		private boolean chunkCanBreak;
		private boolean chunkCanContinue;
		private boolean hasOutlineMaField;
		private boolean hasOutlineSimField;
		private IExpression<?> rootCompiledExpr;
		private boolean rootExprFellBack;
		/** True if the expression being compiled may inspect {@code scope.getAgent()} / {@code getSimulation()}. */
		private boolean exprUsesScopeAgent;
		/** Hoisted local holding {@code scope.getSimulation()} inside loops/iterators reading globals, or -1. */
		private int hoistedSimSlot = -1;
		/** Loop-invariant map-key hashCode slots: maps a JVM REF local slot to a hoisted {@code int} hash slot. */
		private final Map<Integer, Integer> hoistedKeyHashSlots = new HashMap<>();
		private ClassDesc inlineAgentClass;
		private ClassDesc inlineAgentBase;
		/** Hoisted local holding {@code (inlineAgentClass) self} when inside a generated species class. */
		private int typedSelfSlot = -1;

		// Roadmap #11: SoA Grid stepping state (hoisted column arrays & cell index)
		private boolean soaActive;
		private int soaAgentsSlot = -1;
		private int soaIdxSlot = -1;
		private int soaStorageSlot = -1;

		// Stage 2 completeness: intra-basic-block CSE cache for slotted self/global reads.
		private static final int MAX_BB_SLOT_CACHE = 32;
		private final Map<Long, LocalSlot> bbSlotCache = new HashMap<>();

		private static long selfSlotKey(final byte sk, final int idx) {
			return ((long) (sk & 0xFF) << 32) | (idx & 0xFFFFFFFFL);
		}

		private static long globalSlotKey(final byte sk, final int idx) {
			return (1L << 40) | ((long) (sk & 0xFF) << 32) | (idx & 0xFFFFFFFFL);
		}

		private static long dotSlotKey(final int objSlot, final byte sk, final int idx) {
			return (2L << 56) | ((long) (objSlot & 0xFFFF) << 40) | ((long) (sk & 0xFF) << 32) | (idx & 0xFFFFFFFFL);
		}

		private void invalidateDotSlots() {
			if (bbSlotCache.isEmpty()) return;
			bbSlotCache.keySet().removeIf(k -> (k >>> 56) == 2L);
		}

		private void invalidateSlotCache() {
			if (!bbSlotCache.isEmpty()) { bbSlotCache.clear(); }
		}

		private void invalidateSelfSlot(final byte sk, final int idx) {
			if (bbSlotCache.isEmpty()) return;
			bbSlotCache.remove(selfSlotKey(sk, idx));
			if (ownerClass == modelSpecies) { bbSlotCache.remove(globalSlotKey(sk, idx)); }
			// Self may alias an active 'each' element in the same species.
			invalidateDotSlots();
		}

		private void invalidateGlobalSlot(final byte sk, final int idx) {
			if (bbSlotCache.isEmpty()) return;
			bbSlotCache.remove(globalSlotKey(sk, idx));
			if (ownerClass == modelSpecies) { bbSlotCache.remove(selfSlotKey(sk, idx)); }
			invalidateDotSlots();
		}

		private Map<Long, LocalSlot> snapshotSlotCache() {
			return bbSlotCache.isEmpty() ? Map.of() : new HashMap<>(bbSlotCache);
		}

		private void restoreSlotCache(final Map<Long, LocalSlot> snap) {
			bbSlotCache.clear();
			if (!snap.isEmpty()) { bbSlotCache.putAll(snap); }
		}

		/**
		 * Keeps only entries initialized before the branch ({@code snap}, ensuring JVM local dominance) whose exact
		 * {@link LocalSlot} survived both branch exits without invalidation or reassignment.
		 */
		private void mergeSlotCache(final Map<Long, LocalSlot> snap, final Map<Long, LocalSlot> branch1,
				final Map<Long, LocalSlot> branch2) {
			bbSlotCache.clear();
			if (snap.isEmpty() || branch1.isEmpty() || branch2.isEmpty()) return;
			for (final Map.Entry<Long, LocalSlot> e : snap.entrySet()) {
				final Long k = e.getKey();
				final LocalSlot v = e.getValue();
				if (branch1.get(k) == v && branch2.get(k) == v) { bbSlotCache.put(k, v); }
			}
		}

		private JvmKind cacheSlotValue(final CodeBuilder cb, final long key, final JvmKind kind) {
			if (bbSlotCache.size() < MAX_BB_SLOT_CACHE) {
				final LocalSlot cached = new LocalSlot(allocLocal(kind), kind);
				if (kind == JvmKind.DOUBLE) {
					cb.dup2();
				} else {
					cb.dup();
				}
				storeLocal(cb, cached);
				bbSlotCache.put(key, cached);
			}
			return kind;
		}
		private int soaInitMask0Slot = -1;
		private int soaAllInitSlot = -1;
		private int[] soaIntColSlots;
		private int[] soaDoubleColSlots;
		private int[] soaBoolColSlots;
		private int[] soaObjColSlots;
		private int soaGridValueSlot = -1;
		private int soaPixelsSlot = -1;
		private int soaNumColsSlot = -1;

		private int soaColSlot(final byte sk, final int idx) {
			if (!soaActive || idx < 0) return -1;
			return switch (sk) {
				case AttributeLayout.SLOT_INT -> soaIntColSlots != null && idx < soaIntColSlots.length
						? soaIntColSlots[idx] : -1;
				case AttributeLayout.SLOT_DOUBLE -> soaDoubleColSlots != null && idx < soaDoubleColSlots.length
						? soaDoubleColSlots[idx] : -1;
				case AttributeLayout.SLOT_BOOL -> soaBoolColSlots != null && idx < soaBoolColSlots.length
						? soaBoolColSlots[idx] : -1;
				case AttributeLayout.SLOT_OBJECT -> soaObjColSlots != null && idx < soaObjColSlots.length
						? soaObjColSlots[idx] : -1;
				default -> -1;
			};
		}

		private void emitSoaSlotPut(final CodeBuilder cb, final byte sk, final int idx, final int bit,
				final LocalSlot valueSlot) {
			final int colSlot = soaColSlot(sk, idx);
			cb.aload(colSlot);
			cb.iload(soaIdxSlot);
			loadLocal(cb, valueSlot);
			switch (sk) {
				case AttributeLayout.SLOT_INT -> cb.iastore();
				case AttributeLayout.SLOT_DOUBLE -> cb.dastore();
				case AttributeLayout.SLOT_BOOL -> cb.bastore();
				default -> cb.aastore();
			}
			if (bit >= 0 && bit < 64 && soaInitMask0Slot >= 0) {
				final Label skipMark = cb.newLabel();
				if (soaAllInitSlot >= 0) {
					cb.iload(soaAllInitSlot);
					cb.ifne(skipMark);
				}
				cb.aload(soaInitMask0Slot);
				cb.iload(soaIdxSlot);
				cb.dup2();
				cb.laload();
				cb.loadConstant(1L << bit);
				cb.lor();
				cb.lastore();
				cb.labelBinding(skipMark);
			} else if (bit >= 64 && soaStorageSlot >= 0) {
				cb.aload(soaStorageSlot);
				cb.iload(soaIdxSlot);
				cb.loadConstant(bit);
				cb.invokeinterface(CD_IGRID_SOA, "markSlotInitialized", MTD_SOA_MARK_SLOT);
			}
		}

		/** Allocates and initializes {@link #typedSelfSlot} once at entry (caller guarantees {@code self} matches). */
		void initTypedSelf(final CodeBuilder cb) {
			if (inlineAgentClass == null) return;
			typedSelfSlot = allocLocal(JvmKind.REF);
			cb.aload(SELF_SLOT);
			cb.checkcast(inlineAgentClass);
			cb.astore(typedSelfSlot);
		}

		/** Resolves a verified inline field slot descriptor on {@link #inlineAgentClass}, or {@code null}. */
		private AttributeLayout.Slot resolveInlineSlot(final IClass cls, final byte sk, final int idx, final int bit) {
			if (inlineAgentClass == null || typedSelfSlot < 0 || cls != ownerClass || sk == AttributeLayout.SLOT_NONE)
				return null;
			final AttributeLayout layout = ownerClass == null ? null : ownerClass.getAttributeLayout();
			if (layout == null || layout.isEmpty()) return null;
			return switch (sk) {
				case AttributeLayout.SLOT_INT -> idx >= 0 && idx < layout.intCount()
						? new AttributeLayout.Slot(null, sk, idx, bit) : null;
				case AttributeLayout.SLOT_DOUBLE -> idx >= 0 && idx < layout.doubleCount()
						? new AttributeLayout.Slot(null, sk, idx, bit) : null;
				case AttributeLayout.SLOT_BOOL -> idx >= 0 && idx < layout.boolCount()
						? new AttributeLayout.Slot(null, sk, idx, bit) : null;
				case AttributeLayout.SLOT_OBJECT -> idx >= 0 && idx < layout.objCount()
						? new AttributeLayout.Slot(null, sk, idx, bit) : null;
				default -> null;
			};
		}

		private static String fieldPrefixFor(final byte sk) {
			return switch (sk) {
				case AttributeLayout.SLOT_INT -> "_i";
				case AttributeLayout.SLOT_DOUBLE -> "_d";
				case AttributeLayout.SLOT_BOOL -> "_b";
				default -> "_o";
			};
		}

		private static ClassDesc fieldDescFor(final byte sk) {
			return switch (sk) {
				case AttributeLayout.SLOT_INT -> CD_int;
				case AttributeLayout.SLOT_DOUBLE -> CD_double;
				case AttributeLayout.SLOT_BOOL -> CD_boolean;
				default -> CD_Object;
			};
		}

		private void emitDirectSlotPut(final CodeBuilder cb, final byte sk, final int idx, final int bit,
				final LocalSlot valueSlot) {
			cb.aload(typedSelfSlot);
			loadLocal(cb, valueSlot);
			cb.putfield(inlineAgentClass, fieldPrefixFor(sk) + idx, fieldDescFor(sk));
			cb.aload(typedSelfSlot);
			cb.loadConstant(bit);
			cb.invokevirtual(inlineAgentBase, "markSlotInitialized", MethodTypeDesc.of(CD_void, CD_int));
		}

		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies, final int scopeSlot,
				final int selfSlot, final int lastResultSlot, final int firstFreeSlot) {
			this(analysis, ownerClass, modelSpecies, scopeSlot, selfSlot, lastResultSlot, firstFreeSlot, new ArrayList<>());
		}

		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies, final int scopeSlot,
				final int selfSlot, final int lastResultSlot, final int firstFreeSlot, final List<Object> classData) {
			this.classData = classData;
			this.analysis = analysis;
			this.ownerClass = ownerClass;
			this.modelSpecies = modelSpecies;
			this.SCOPE_SLOT = scopeSlot;
			this.SELF_SLOT = selfSlot;
			this.LAST_RESULT_SLOT = lastResultSlot;
			this.nextLocalSlot = firstFreeSlot;
			this.directAction = null;
			this.actionReturnKind = JvmKind.REF;
			this.actionNeedsFrame = false;
		}

		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies) {
			this(analysis, ownerClass, modelSpecies, 1, 2, 3, 4);
			allocateSequenceLocals();
		}

		private void allocateSequenceLocals() {
			for (final Map.Entry<String, JvmKind> entry : analysis.localKinds().entrySet()) {
				final String name = entry.getKey();
				if (analysis.isJvmLocal(name)) {
					final JvmKind kind = entry.getValue();
					jvmLocals.put(name, new LocalSlot(allocLocal(kind), kind));
				}
			}
		}

		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies,
				final ActionStatement directAction, final String[] formalNames, final JvmKind[] formalKinds,
				final int[] paramSlots, final int paramEndSlot, final JvmKind actionReturnKind) {
			this.classData = new ArrayList<>();
			this.analysis = analysis;
			this.ownerClass = ownerClass;
			this.modelSpecies = modelSpecies;
			this.SCOPE_SLOT = 0;
			this.SELF_SLOT = 1;
			this.LAST_RESULT_SLOT = paramEndSlot;
			this.nextLocalSlot = paramEndSlot + 1;
			this.directAction = directAction;
			this.actionReturnKind = actionReturnKind;
			this.actionNeedsFrame = analysis.needsLocalFrame();
			for (int i = 0; i < formalNames.length; i++) {
				if (analysis.isJvmLocal(formalNames[i])) {
					jvmLocals.put(formalNames[i], new LocalSlot(paramSlots[i], formalKinds[i]));
					paramLocalNames.add(formalNames[i]);
				}
			}
			for (final Map.Entry<String, JvmKind> entry : analysis.localKinds().entrySet()) {
				final String name = entry.getKey();
				if (analysis.isJvmLocal(name) && !paramLocalNames.contains(name)) {
					final JvmKind kind = entry.getValue();
					jvmLocals.put(name, new LocalSlot(allocLocal(kind), kind));
				}
			}
		}

		/** Outlined-mode constructor for huge direct actions: GAML locals live as typed fields on {@code outlineClassDesc}. */
		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies,
				final ActionStatement directAction, final String[] formalNames, final JvmKind[] formalKinds,
				final int[] paramSlots, final JvmKind actionReturnKind, final ClassDesc outlineClassDesc) {
			this.classData = new ArrayList<>();
			this.analysis = analysis;
			this.ownerClass = ownerClass;
			this.modelSpecies = modelSpecies;
			this.SCOPE_SLOT = 1;
			this.SELF_SLOT = 2;
			this.LAST_RESULT_SLOT = 3;
			this.nextLocalSlot = 4;
			this.directAction = directAction;
			this.actionReturnKind = actionReturnKind;
			this.actionNeedsFrame = analysis.needsLocalFrame();
			this.outlineClassDesc = outlineClassDesc;
			int fieldIdx = 0;
			for (int i = 0; i < formalNames.length; i++) {
				if (analysis.isJvmLocal(formalNames[i])) {
					final String fname = "_l" + (fieldIdx++);
					jvmLocals.put(formalNames[i], new LocalSlot(-1, formalKinds[i], fname));
					outlineLocalFields.put(fname, formalKinds[i]);
					paramLocalNames.add(formalNames[i]);
				}
			}
			for (final Map.Entry<String, JvmKind> entry : analysis.localKinds().entrySet()) {
				final String name = entry.getKey();
				if (analysis.isJvmLocal(name) && !paramLocalNames.contains(name)) {
					final JvmKind kind = entry.getValue();
					final String fname = "_l" + (fieldIdx++);
					jvmLocals.put(name, new LocalSlot(-1, kind, fname));
					outlineLocalFields.put(fname, kind);
				}
			}
		}

		/** Outlined-mode constructor for huge statement sequences. */
		Emitter(final Analysis analysis, final IClass ownerClass, final IClass modelSpecies,
				final ClassDesc outlineClassDesc) {
			this.classData = new ArrayList<>();
			this.analysis = analysis;
			this.ownerClass = ownerClass;
			this.modelSpecies = modelSpecies;
			this.SCOPE_SLOT = 1;
			this.SELF_SLOT = 2;
			this.LAST_RESULT_SLOT = 3;
			this.nextLocalSlot = 4;
			this.directAction = null;
			this.actionReturnKind = JvmKind.REF;
			this.actionNeedsFrame = false;
			this.outlineClassDesc = outlineClassDesc;
			int fieldIdx = 0;
			for (final Map.Entry<String, JvmKind> entry : analysis.localKinds().entrySet()) {
				final String name = entry.getKey();
				if (analysis.isJvmLocal(name)) {
					final JvmKind kind = entry.getValue();
					final String fname = "_l" + (fieldIdx++);
					jvmLocals.put(name, new LocalSlot(-1, kind, fname));
					outlineLocalFields.put(fname, kind);
				}
			}
		}

		/**
		 * Returns the lowest safe {@link #nextLocalSlot} watermark at or above {@code mark}, keeping any slot still
		 * referenced by {@link #bbSlotCache} live while recycling short-lived statement temporaries.
		 */
		private int minLiveSlotAfter(final int mark) {
			int high = mark;
			for (final LocalSlot s : bbSlotCache.values()) {
				if (s.fieldName == null) {
					final int end = s.index + s.kind.slotWidth();
					if (end > high) { high = end; }
				}
			}
			return high;
		}

		private int allocLocal(final JvmKind kind) {
			final int slot = nextLocalSlot;
			nextLocalSlot += kind.slotWidth();
			return slot;
		}

		private int allocLong() {
			final int slot = nextLocalSlot;
			nextLocalSlot += 2;
			return slot;
		}

		private int addClassData(final Object value) {
			final int idx = classData.size();
			classData.add(value);
			return idx;
		}

		private void emitLoadConst(final CodeBuilder cb, final Object value, final ClassDesc desc) {
			final int idx = addClassData(value);
			cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", desc, idx));
		}

		void emitSoaGridStepBatch(final CodeBuilder cb, final ISpecies species, final AttributeLayout layout,
				final IVariable[] vars, final IStatement[] reflexes, final ICompiledStatement[] compiledReflexes,
				final SoaScan scan, final ICompiledSpeciesStep fallbackStep) {
			final int AGENTS_SLOT = SCOPE_SLOT + 1;
			final int BEGIN_SLOT = SCOPE_SLOT + 2;
			final int END_SLOT = SCOPE_SLOT + 3;
			final int gridSlot = allocLocal(JvmKind.REF);
			final int exSlot = allocLocal(JvmKind.REF);
			final int idxSlot = allocLocal(JvmKind.INT);
			final int agentSlot = scan.needsScopePush ? allocLocal(JvmKind.REF) : -1;
			final int pushedSlot = scan.needsScopePush ? allocLocal(JvmKind.BOOL) : -1;

			cb.aconst_null();
			cb.astore(SELF_SLOT);
			cb.aconst_null();
			cb.astore(LAST_RESULT_SLOT);
			if (agentSlot >= 0) {
				cb.aconst_null();
				cb.astore(agentSlot);
			}

			// Fast return on empty slice [begin, end).
			final Label nonEmptyRange = cb.newLabel();
			cb.iload(BEGIN_SLOT);
			cb.iload(END_SLOT);
			cb.if_icmplt(nonEmptyRange);
			cb.iconst_1();
			cb.ireturn();
			cb.labelBinding(nonEmptyRange);

			// Stop immediately if scope was already interrupted before stepping this grid.
			final Label notInterruptedAtEntry = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(notInterruptedAtEntry);
			cb.iconst_0();
			cb.ireturn();
			cb.labelBinding(notInterruptedAtEntry);

			// Verify dense living SoA grid preconditions for [begin, end); otherwise delegate to fallback stepBatch.
			final Label useFallback = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, species, CD_ISPECIES);
			cb.aload(AGENTS_SLOT);
			cb.iload(BEGIN_SLOT);
			cb.iload(END_SLOT);
			if (scan.usesColorPixels || scan.usesGridCoords) { cb.iconst_1(); } else { cb.iconst_0(); }
			cb.invokestatic(CD_RUNTIME, "resolveSoaGridRange", MTD_RESOLVE_SOA_GRID_RANGE);
			cb.dup();
			cb.astore(gridSlot);
			cb.ifnull(useFallback);

			// Fetch IGridColumnStorage once and hoist all accessed SoA column arrays + grid built-in arrays.
			final boolean hasLayout = layout != null && !layout.isEmpty();
			if (hasLayout) {
				soaStorageSlot = allocLocal(JvmKind.REF);
				cb.aload(gridSlot);
				cb.invokeinterface(CD_IGRID, "getColumnStorage", MTD_GRID_GET_SOA);
				cb.astore(soaStorageSlot);
			}

			soaActive = true;
			soaAgentsSlot = AGENTS_SLOT;
			soaIdxSlot = idxSlot;
			if (hasLayout && soaStorageSlot >= 0) {
				if (layout.intCount() > 0) {
					soaIntColSlots = new int[layout.intCount()];
					Arrays.fill(soaIntColSlots, -1);
					for (int c = scan.usedInt.nextSetBit(0); c >= 0; c = scan.usedInt.nextSetBit(c + 1)) {
						if (c < soaIntColSlots.length) {
							final int slot = allocLocal(JvmKind.REF);
							soaIntColSlots[c] = slot;
							cb.aload(soaStorageSlot);
							cb.loadConstant(c);
							cb.invokeinterface(CD_IGRID_SOA, "intCol", MTD_SOA_INT_COL);
							cb.astore(slot);
						}
					}
				}
				if (layout.doubleCount() > 0) {
					soaDoubleColSlots = new int[layout.doubleCount()];
					Arrays.fill(soaDoubleColSlots, -1);
					for (int c = scan.usedDouble.nextSetBit(0); c >= 0; c = scan.usedDouble.nextSetBit(c + 1)) {
						if (c < soaDoubleColSlots.length) {
							final int slot = allocLocal(JvmKind.REF);
							soaDoubleColSlots[c] = slot;
							cb.aload(soaStorageSlot);
							cb.loadConstant(c);
							cb.invokeinterface(CD_IGRID_SOA, "doubleCol", MTD_SOA_DBL_COL);
							cb.astore(slot);
						}
					}
				}
				if (layout.boolCount() > 0) {
					soaBoolColSlots = new int[layout.boolCount()];
					Arrays.fill(soaBoolColSlots, -1);
					for (int c = scan.usedBool.nextSetBit(0); c >= 0; c = scan.usedBool.nextSetBit(c + 1)) {
						if (c < soaBoolColSlots.length) {
							final int slot = allocLocal(JvmKind.REF);
							soaBoolColSlots[c] = slot;
							cb.aload(soaStorageSlot);
							cb.loadConstant(c);
							cb.invokeinterface(CD_IGRID_SOA, "boolCol", MTD_SOA_BOOL_COL);
							cb.astore(slot);
						}
					}
				}
				if (layout.objCount() > 0) {
					soaObjColSlots = new int[layout.objCount()];
					Arrays.fill(soaObjColSlots, -1);
					for (int c = scan.usedObj.nextSetBit(0); c >= 0; c = scan.usedObj.nextSetBit(c + 1)) {
						if (c < soaObjColSlots.length) {
							final int slot = allocLocal(JvmKind.REF);
							soaObjColSlots[c] = slot;
							cb.aload(soaStorageSlot);
							cb.loadConstant(c);
							cb.invokeinterface(CD_IGRID_SOA, "objCol", MTD_SOA_OBJ_COL);
							cb.astore(slot);
						}
					}
				}
				if (scan.accessedBits0 != 0L) {
					soaInitMask0Slot = allocLocal(JvmKind.REF);
					cb.aload(soaStorageSlot);
					cb.invokeinterface(CD_IGRID_SOA, "initMask0", MTD_SOA_INIT_MASK0);
					cb.astore(soaInitMask0Slot);

					if (!scan.hasExtraBits) {
						soaAllInitSlot = allocLocal(JvmKind.BOOL);
						emitRefreshSoaAllInit(cb, scan.accessedBits0);
					}
				}
			}
			if (scan.usesGridValue) {
				soaGridValueSlot = allocLocal(JvmKind.REF);
				cb.aload(gridSlot);
				cb.invokeinterface(CD_IGRID, "getGridValue", MTD_GRID_GET_VALS);
				cb.dup();
				cb.astore(soaGridValueSlot);
				cb.ifnull(useFallback);
			}
			if (scan.usesColorPixels) {
				soaPixelsSlot = allocLocal(JvmKind.REF);
				cb.aload(gridSlot);
				cb.invokeinterface(CD_IGRID, "supportImagePixels", MTD_GRID_GET_PIXELS);
				cb.dup();
				cb.astore(soaPixelsSlot);
				cb.ifnull(useFallback);
			}
			if (scan.usesGridCoords) {
				soaNumColsSlot = allocLocal(JvmKind.INT);
				cb.aload(gridSlot);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_IGRID, "getCols", MTD_GRID_GET_COLS);
				cb.dup();
				cb.istore(soaNumColsSlot);
				cb.ifle(useFallback);
			}

			// Phased execution (SIMD passes + coalesced zero-push scalar SoA passes) vs push-wrapped cell loop.
			if (!scan.needsScopePush && scan.phases != null) {
				boolean needInitRefresh = false;
				for (int pi = 0; pi < scan.phases.size(); pi++) {
					final SoaPhase phase = scan.phases.get(pi);
					if (pi > 0) {
						final Label phaseNotInt = cb.newLabel();
						cb.aload(SCOPE_SLOT);
						cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
						cb.ifeq(phaseNotInt);
						cb.iconst_0();
						cb.ireturn();
						cb.labelBinding(phaseNotInt);
					}
					if (phase instanceof SoaPhase.SimdPhase sp) {
						final Label simdDone = cb.newLabel();
						final Label simdScalarFallback = cb.newLabel();
						// Full-grid SIMD kernels operate on [0, N); parallel sub-slices run the scalar SoA phase.
						cb.iload(BEGIN_SLOT);
						cb.ifne(simdScalarFallback);
						cb.iload(END_SLOT);
						cb.aload(AGENTS_SLOT);
						cb.arraylength();
						cb.if_icmpne(simdScalarFallback);
						emitLoadConst(cb, sp.kernel(), CD_GRID_VEC_KERNEL);
						cb.aload(SCOPE_SLOT);
						cb.aload(gridSlot);
						if (soaStorageSlot >= 0) {
							cb.aload(soaStorageSlot);
						} else {
							cb.aload(gridSlot);
							cb.invokeinterface(CD_IGRID, "getColumnStorage", MTD_GRID_GET_SOA);
						}
						cb.iload(END_SLOT);
						cb.invokestatic(CD_RUNTIME, "execVectorKernel", MTD_EXEC_VEC_KERNEL);
						cb.ifne(simdDone);
						cb.labelBinding(simdScalarFallback);
						// Runtime SIMD decline (or parallel sub-slice): run exact scalar zero-push SoA phase.
						if (needInitRefresh && soaAllInitSlot >= 0) { emitRefreshSoaAllInit(cb, scan.accessedBits0); }
						emitZeroPushScalarPhase(cb, idxSlot, BEGIN_SLOT, END_SLOT, exSlot, List.of(sp.fallback()));
						cb.labelBinding(simdDone);
						needInitRefresh = true;
					} else if (phase instanceof SoaPhase.ScalarPhase sc) {
						if (needInitRefresh && soaAllInitSlot >= 0) {
							emitRefreshSoaAllInit(cb, scan.accessedBits0);
							needInitRefresh = false;
						}
						emitZeroPushScalarPhase(cb, idxSlot, BEGIN_SLOT, END_SLOT, exSlot, sc.items());
					}
				}
			} else if (!scan.needsScopePush) {
				final List<SoaScalarWork> all = new ArrayList<>(vars.length + reflexes.length);
				for (final IVariable v : vars) {
					if (v != null && v.getUpdateExpression() != null) {
						all.add(new SoaScalarWork.VarUpdate(v, v.getUpdateExpression()));
					}
				}
				for (int ri = 0; ri < reflexes.length; ri++) {
					all.add(new SoaScalarWork.FullReflex((AbstractStatementSequence) reflexes[ri],
							scan.reflexAnalyses[ri]));
				}
				emitZeroPushScalarPhase(cb, idxSlot, BEGIN_SLOT, END_SLOT, exSlot, all);
			} else {
				final Label loopHead = cb.newLabel();
				final Label loopCont = cb.newLabel();
				final Label loopExit = cb.newLabel();
				cb.iload(BEGIN_SLOT);
				cb.istore(idxSlot);

				cb.labelBinding(loopHead);
				cb.iload(idxSlot);
				cb.iload(END_SLOT);
				cb.if_icmpge(loopExit);

				final Label notInt = cb.newLabel();
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
				cb.ifeq(notInt);
				cb.iconst_0();
				cb.ireturn();
				cb.labelBinding(notInt);

				cb.aload(AGENTS_SLOT);
				cb.iload(idxSlot);
				cb.aaload();
				cb.dup();
				final Label notNull = cb.newLabel();
				cb.ifnonnull(notNull);
				cb.pop();
				cb.goto_(loopCont);
				cb.labelBinding(notNull);
				cb.checkcast(CD_IAGENT);
				cb.astore(agentSlot);
				cb.aload(agentSlot);
				cb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
				cb.ifne(loopCont);

				cb.aload(agentSlot);
				cb.astore(SELF_SLOT);
				cb.aload(SCOPE_SLOT);
				cb.aload(agentSlot);
				cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_OBJ);
				cb.istore(pushedSlot);

				cb.trying(tryCb -> {
					final Label afterBody = tryCb.newLabel();
					final int totalSteps = vars.length + reflexes.length;
					int stepIdx = 0;

					for (int vi = 0; vi < vars.length; vi++) {
						stepIdx++;
						final IVariable v = vars[vi];
						final IExpression<?> ue = v == null ? null : v.getUpdateExpression();
						if (ue != null) { emitSpeciesVarUpdate(tryCb, v, ue); }
						if (stepIdx < totalSteps) { emitDeadOrInterruptedJump(tryCb, agentSlot, afterBody); }
					}
					for (int ri = 0; ri < reflexes.length; ri++) {
						stepIdx++;
						final IStatement reflex = reflexes[ri];
						if (scan.inlineReflex[ri]) {
							emitInlinedSoaReflex(tryCb, (AbstractStatementSequence) reflex, scan.reflexAnalyses[ri]);
						} else {
							final ICompiledStatement compiledReflex = compiledReflexes[ri];
							final IExpression<?> whenExpr =
									compiledReflex == null ? null : reflex.getFacet(IKeyword.WHEN);
							final Label nextReflex = tryCb.newLabel();
							if (whenExpr != null) {
								emitExprAs(tryCb, whenExpr, JvmKind.BOOL);
								tryCb.ifeq(nextReflex);
							}
							if (compiledReflex != null) {
								final boolean needsFrame =
										reflex instanceof AbstractStatementSequence rseq && rseq.isCompiledNeedsFrame();
								tryCb.aload(SCOPE_SLOT);
								tryCb.aload(SELF_SLOT);
								emitLoadConst(tryCb, compiledReflex, CD_COMPILED_STMT);
								emitLoadConst(tryCb, reflex, CD_ISTMT);
								tryCb.invokestatic(CD_RUNTIME, needsFrame ? "execFramedCompiled" : "execReflexCompiled",
										MTD_EXEC_REFLEX_COMPILED);
							} else {
								tryCb.aload(SCOPE_SLOT);
								emitLoadConst(tryCb, reflex, CD_ISTMT);
								tryCb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
								tryCb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
								tryCb.ifne(afterBody);
							}
							tryCb.labelBinding(nextReflex);
						}
						if (stepIdx < totalSteps) { emitDeadOrInterruptedJump(tryCb, agentSlot, afterBody); }
					}

					tryCb.labelBinding(afterBody);
					final Label noPop = tryCb.newLabel();
					tryCb.iload(pushedSlot);
					tryCb.ifeq(noPop);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aload(agentSlot);
					tryCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					tryCb.labelBinding(noPop);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					final Label noPop = handlerCb.newLabel();
					handlerCb.iload(pushedSlot);
					handlerCb.ifeq(noPop);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aload(agentSlot);
					handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					handlerCb.labelBinding(noPop);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aload(exSlot);
					handlerCb.invokestatic(CD_RUNTIME, "handleStepException", MTD_HANDLE_STEP_EX);
					handlerCb.ireturn();
				}));

				cb.labelBinding(loopCont);
				cb.iinc(idxSlot, 1);
				cb.goto_(loopHead);
				cb.labelBinding(loopExit);
			}

			soaActive = false;
			cb.iconst_1();
			cb.ireturn();

			// Cold fallback: delegate to standard per-agent compiled stepBatch (custom schedules, dead cells, etc.).
			cb.labelBinding(useFallback);
			emitLoadConst(cb, fallbackStep, CD_COMPILED_STEP);
			cb.aload(SCOPE_SLOT);
			cb.aload(AGENTS_SLOT);
			cb.iload(BEGIN_SLOT);
			cb.iload(END_SLOT);
			cb.invokeinterface(CD_COMPILED_STEP, "stepBatch", MTD_STEP_BATCH_RANGE);
			cb.ireturn();
		}

		private void emitRefreshSoaAllInit(final CodeBuilder cb, final long accessedBits0) {
			final Label notAll = cb.newLabel();
			final Label allDone = cb.newLabel();
			cb.aload(soaStorageSlot);
			cb.invokeinterface(CD_IGRID_SOA, "fullyInitializedMask", MTD_SOA_FULLY_INIT);
			cb.loadConstant(accessedBits0);
			cb.land();
			cb.loadConstant(accessedBits0);
			cb.lcmp();
			cb.ifne(notAll);
			cb.iconst_1();
			cb.goto_(allDone);
			cb.labelBinding(notAll);
			cb.iconst_0();
			cb.labelBinding(allDone);
			cb.istore(soaAllInitSlot);
		}

		private void emitZeroPushScalarPhase(final CodeBuilder cb, final int idxSlot, final int beginSlot,
				final int endSlot, final int exSlot, final List<SoaScalarWork> items) {
			cb.trying(tryCb -> {
				final Label loopHead = tryCb.newLabel();
				final Label loopExit = tryCb.newLabel();
				tryCb.iload(beginSlot);
				tryCb.istore(idxSlot);
				tryCb.labelBinding(loopHead);
				tryCb.iload(idxSlot);
				tryCb.iload(endSlot);
				tryCb.if_icmpge(loopExit);

				// Check scope.interrupted() once every 256 cells so C2 can auto-vectorize inner chunks.
				final Label skipIntCheck = tryCb.newLabel();
				tryCb.iload(idxSlot);
				tryCb.loadConstant(255);
				tryCb.iand();
				tryCb.ifne(skipIntCheck);
				tryCb.aload(SCOPE_SLOT);
				tryCb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
				tryCb.ifeq(skipIntCheck);
				tryCb.iconst_0();
				tryCb.ireturn();
				tryCb.labelBinding(skipIntCheck);

				for (final SoaScalarWork work : items) { emitSoaScalarWork(tryCb, work); }

				tryCb.iinc(idxSlot, 1);
				tryCb.goto_(loopHead);
				tryCb.labelBinding(loopExit);
			}, catchCb -> catchCb.catchingAll(handlerCb -> {
				handlerCb.astore(exSlot);
				handlerCb.aload(SCOPE_SLOT);
				handlerCb.aload(exSlot);
				handlerCb.invokestatic(CD_RUNTIME, "handleStepException", MTD_HANDLE_STEP_EX);
				handlerCb.ireturn();
			}));
		}

		private void emitSoaScalarWork(final CodeBuilder cb, final SoaScalarWork work) {
			switch (work) {
				case SoaScalarWork.VarUpdate vu -> emitSpeciesVarUpdate(cb, vu.var(), vu.updateExpr());
				case SoaScalarWork.FullReflex fr -> emitInlinedSoaReflex(cb, fr.reflex(), fr.analysis());
				case SoaScalarWork.GuardedStmts gs -> emitInlinedSoaStmts(cb, gs.whenExpr(), gs.stmts(), gs.analysis());
				case SoaScalarWork.IfElseSetFallback fb -> emitInlinedSoaIfElseSet(cb, fb.whenExpr(), fb.condExpr(),
						fb.thenSet(), fb.elseSet(), fb.analysis());
			}
		}

		/** Emits a frameless grid reflex inline inside the SoA loop so all self attribute accesses hit column arrays. */
		private void emitInlinedSoaReflex(final CodeBuilder cb, final AbstractStatementSequence reflex,
				final Analysis rAnalysis) {
			emitInlinedSoaStmts(cb, reflex.getFacet(IKeyword.WHEN), reflex.getCommands(), rAnalysis);
		}

		private void emitInlinedSoaStmts(final CodeBuilder cb, final IExpression<?> whenExpr, final IStatement[] cmds,
				final Analysis rAnalysis) {
			final Label nextBlock = cb.newLabel();
			if (whenExpr != null) {
				emitExprAs(cb, whenExpr, JvmKind.BOOL);
				cb.ifeq(nextBlock);
			}
			final Analysis savedAnalysis = this.analysis;
			final Map<String, LocalSlot> savedLocals = new HashMap<>(this.jvmLocals);
			final Label savedRetLabel = this.inlineReturnLabel;
			final LocalSlot savedRetSlot = this.inlineReturnSlot;
			this.analysis = rAnalysis;
			this.jvmLocals.clear();
			this.inlineReturnLabel = nextBlock;
			this.inlineReturnSlot = new LocalSlot(LAST_RESULT_SLOT, JvmKind.REF);
			try {
				for (final Map.Entry<String, JvmKind> entry : rAnalysis.localKinds().entrySet()) {
					if (!rAnalysis.escapedLocals().contains(entry.getKey())) {
						final LocalSlot slot = new LocalSlot(allocLocal(entry.getValue()), entry.getValue());
						this.jvmLocals.put(entry.getKey(), slot);
						emitDefaultForLocal(cb, null, slot);
					}
				}
				emitStatements(cb, cmds, false);
			} finally {
				this.analysis = savedAnalysis;
				this.jvmLocals.clear();
				this.jvmLocals.putAll(savedLocals);
				this.inlineReturnLabel = savedRetLabel;
				this.inlineReturnSlot = savedRetSlot;
			}
			cb.labelBinding(nextBlock);
		}

		private void emitInlinedSoaIfElseSet(final CodeBuilder cb, final IExpression<?> whenExpr,
				final IExpression<?> condExpr, final IStatement thenSet, final IStatement elseSet,
				final Analysis rAnalysis) {
			final Label done = cb.newLabel();
			if (whenExpr != null) {
				emitExprAs(cb, whenExpr, JvmKind.BOOL);
				cb.ifeq(done);
			}
			final Analysis savedAnalysis = this.analysis;
			final Map<String, LocalSlot> savedLocals = new HashMap<>(this.jvmLocals);
			final Label savedRetLabel = this.inlineReturnLabel;
			final LocalSlot savedRetSlot = this.inlineReturnSlot;
			this.analysis = rAnalysis;
			this.jvmLocals.clear();
			this.inlineReturnLabel = done;
			this.inlineReturnSlot = new LocalSlot(LAST_RESULT_SLOT, JvmKind.REF);
			try {
				final Label elseLabel = cb.newLabel();
				emitExprAs(cb, condExpr, JvmKind.BOOL);
				cb.ifeq(elseLabel);
				if (thenSet != null) { emitAssign(cb, thenSet, false, false); }
				if (elseSet != null) {
					cb.goto_(done);
					cb.labelBinding(elseLabel);
					emitAssign(cb, elseSet, false, false);
				} else {
					cb.labelBinding(elseLabel);
				}
			} finally {
				this.analysis = savedAnalysis;
				this.jvmLocals.clear();
				this.jvmLocals.putAll(savedLocals);
				this.inlineReturnLabel = savedRetLabel;
				this.inlineReturnSlot = savedRetSlot;
			}
			cb.labelBinding(done);
		}

		void emitSpeciesStepBatch(final CodeBuilder cb, final ISpecies species, final IVariable[] vars,
				final IStatement[] reflexes, final ICompiledStatement[] compiledReflexes,
				final CompiledFsmState[] compiledStates, final boolean notifyStateListeners) {
			final int AGENTS_SLOT = SCOPE_SLOT + 1;
			final int BEGIN_SLOT = SCOPE_SLOT + 2;
			final int END_SLOT = SCOPE_SLOT + 3;
			final int idxSlot = allocLocal(JvmKind.INT);
			final int agentSlot = allocLocal(JvmKind.REF);
			final int pushedSlot = allocLocal(JvmKind.BOOL);
			final int exSlot = allocLocal(JvmKind.REF);
			final int stNameSlot = compiledStates != null ? allocLocal(JvmKind.REF) : -1;
			if (inlineAgentClass != null) {
				typedSelfSlot = allocLocal(JvmKind.REF);
				cb.aconst_null();
				cb.astore(typedSelfSlot);
			}

			cb.aconst_null();
			cb.astore(SELF_SLOT);
			cb.aconst_null();
			cb.astore(LAST_RESULT_SLOT);
			cb.aconst_null();
			cb.astore(agentSlot);
			if (stNameSlot >= 0) {
				cb.aconst_null();
				cb.astore(stNameSlot);
			}
			cb.iload(BEGIN_SLOT);
			cb.istore(idxSlot);

			// Hoist scope.getSimulation() once for the entire population batch so every when: guard and update:
			// expression skips per-agent ExecutionScope.getSimulation() lookups (whose cache misses after each push).
			final int prevSimSlot = this.hoistedSimSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(species instanceof IExperimentSpecies)) {
				this.hoistedSimSlot = emitHoistSimulation(cb, false);
			}
			try {

			final Label loopHead = cb.newLabel();
			final Label loopCont = cb.newLabel();
			final Label loopExit = cb.newLabel();
			final Label directStep = cb.newLabel();

			cb.labelBinding(loopHead);
			cb.iload(idxSlot);
			cb.iload(END_SLOT);
			cb.if_icmpge(loopExit);

			// Load agents[i], skip null or dead agents.
			cb.aload(AGENTS_SLOT);
			cb.iload(idxSlot);
			cb.aaload();
			cb.dup();
			final Label notNull = cb.newLabel();
			cb.ifnonnull(notNull);
			cb.pop();
			cb.goto_(loopCont);
			cb.labelBinding(notNull);
			cb.checkcast(CD_IAGENT);
			cb.astore(agentSlot);
			cb.aload(agentSlot);
			cb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
			cb.ifne(loopCont);

			// Stop batch if scope was interrupted prior to stepping this agent.
			final Label notInterrupted = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(notInterrupted);
			cb.iconst_0();
			cb.ireturn();
			cb.labelBinding(notInterrupted);

			// Species + standard-agent guard; delegate heterogeneous or custom-subclass agents to scope.step(agent).
			final Label fallbackStep = inlineAgentClass == null ? null : cb.newLabel();
			if (inlineAgentClass != null) {
				cb.aload(agentSlot);
				cb.instanceOf(inlineAgentClass);
				cb.ifeq(fallbackStep);
			}
			cb.aload(agentSlot);
			emitLoadConst(cb, species, CD_ISPECIES);
			cb.invokestatic(CD_RUNTIME, "canDirectStep", MTD_CAN_DIRECT_STEP);
			cb.ifne(directStep);
			if (fallbackStep != null) { cb.labelBinding(fallbackStep); }
			cb.aload(SCOPE_SLOT);
			cb.aload(agentSlot);
			cb.invokestatic(CD_RUNTIME, "stepFallbackAgent", MTD_STEP_FALLBACK);
			cb.ifne(loopCont);
			cb.iconst_0();
			cb.ireturn();

			cb.labelBinding(directStep);
			cb.aload(agentSlot);
			cb.astore(SELF_SLOT);
			if (typedSelfSlot >= 0) {
				cb.aload(agentSlot);
				cb.checkcast(inlineAgentClass);
				cb.astore(typedSelfSlot);
			}
			cb.aload(SCOPE_SLOT);
			cb.aload(agentSlot);
			cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_OBJ);
			cb.istore(pushedSlot);

			cb.trying(tryCb -> {
				invalidateSlotCache();
				final Label afterBody = tryCb.newLabel();
				final int totalSteps = vars.length + reflexes.length + (compiledStates != null ? 1 : 0);
				int stepIdx = 0;

				// 1. Fused updatable variables
				for (final IVariable v : vars) {
					stepIdx++;
					final IExpression<?> updateExpr = v == null ? null : v.getUpdateExpression();
					if (updateExpr != null) { emitSpeciesVarUpdate(tryCb, v, updateExpr); }
					if (stepIdx < totalSteps) {
						tryCb.aload(agentSlot);
						tryCb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
						tryCb.ifne(afterBody);
						tryCb.aload(SCOPE_SLOT);
						tryCb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
						tryCb.ifne(afterBody);
					}
				}

				// 2. Fused ReflexArchitecture reflexes
				for (int ri = 0; ri < reflexes.length; ri++) {
					stepIdx++;
					final IStatement reflex = reflexes[ri];
					final ICompiledStatement compiledReflex = compiledReflexes[ri];
					// A full ReflexStatement fallback evaluates its own guard, which may advance the RNG.
					final IExpression<?> whenExpr = compiledReflex == null ? null : reflex.getFacet(IKeyword.WHEN);
					final Label nextReflex = tryCb.newLabel();
					if (whenExpr != null) {
						emitExprAs(tryCb, whenExpr, JvmKind.BOOL);
						tryCb.ifeq(nextReflex);
					}
					invalidateSlotCache();
					if (compiledReflex != null) {
						final boolean needsFrame =
								reflex instanceof AbstractStatementSequence rseq && rseq.isCompiledNeedsFrame();
						tryCb.aload(SCOPE_SLOT);
						tryCb.aload(SELF_SLOT);
						emitLoadConst(tryCb, compiledReflex, CD_COMPILED_STMT);
						emitLoadConst(tryCb, reflex, CD_ISTMT);
						tryCb.invokestatic(CD_RUNTIME, needsFrame ? "execFramedCompiled" : "execReflexCompiled",
								MTD_EXEC_REFLEX_COMPILED);
					} else {
						tryCb.aload(SCOPE_SLOT);
						emitLoadConst(tryCb, reflex, CD_ISTMT);
						tryCb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
						tryCb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
						tryCb.ifne(afterBody);
					}
					tryCb.labelBinding(nextReflex);
					invalidateSlotCache();
					if (stepIdx < totalSteps) {
						tryCb.aload(agentSlot);
						tryCb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
						tryCb.ifne(afterBody);
						tryCb.aload(SCOPE_SLOT);
						tryCb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
						tryCb.ifne(afterBody);
					}
				}

				// 3. Stage 6B Fused FsmArchitecture state dispatch
				if (compiledStates != null) {
					invalidateSlotCache();
					emitFsmStateDispatch(tryCb, agentSlot, stNameSlot, compiledStates, notifyStateListeners, afterBody);
					invalidateSlotCache();
				}

				tryCb.labelBinding(afterBody);
				invalidateSlotCache();
				final Label noPop = tryCb.newLabel();
				tryCb.iload(pushedSlot);
				tryCb.ifeq(noPop);
				tryCb.aload(SCOPE_SLOT);
				tryCb.aload(agentSlot);
				tryCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
				tryCb.labelBinding(noPop);
			}, catchCb -> catchCb.catchingAll(handlerCb -> {
				handlerCb.astore(exSlot);
				final Label noPop = handlerCb.newLabel();
				handlerCb.iload(pushedSlot);
				handlerCb.ifeq(noPop);
				handlerCb.aload(SCOPE_SLOT);
				handlerCb.aload(agentSlot);
				handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
				handlerCb.labelBinding(noPop);
				handlerCb.aload(SCOPE_SLOT);
				handlerCb.aload(exSlot);
				handlerCb.invokestatic(CD_RUNTIME, "handleStepException", MTD_HANDLE_STEP_EX);
				handlerCb.ireturn();
			}));

			cb.labelBinding(loopCont);
			cb.iinc(idxSlot, 1);
			cb.goto_(loopHead);

			cb.labelBinding(loopExit);
			cb.iconst_1();
			cb.ireturn();
			} finally {
				this.hoistedSimSlot = prevSimSlot;
			}
		}

		private void emitFsmStateDispatch(final CodeBuilder cb, final int agentSlot, final int stNameSlot,
				final CompiledFsmState[] states, final boolean notifyStateListeners, final Label afterBody) {
			// P3: resolve %%currentState%% and %%enter%% slots once at compile time so generated species classes
			// read/write inline fields directly instead of performing named hash lookups every step.
			final AttributeLayout layout = ownerClass != null ? ownerClass.getAttributeLayout() : null;
			final AttributeLayout.Slot curSlotRaw = layout == null ? null : layout.get(IKeyword.CURRENT_STATE);
			final AttributeLayout.Slot enterSlotRaw = layout == null ? null : layout.get(IKeyword.STATE_ENTERED);
			final AttributeLayout.Slot curSlot = curSlotRaw != null && curSlotRaw.kind() == AttributeLayout.SLOT_OBJECT
					&& inlineAgentClass != null && typedSelfSlot >= 0
							? resolveInlineSlot(ownerClass, curSlotRaw.kind(), curSlotRaw.typedIndex(),
									curSlotRaw.bitIndex())
							: null;
			final AttributeLayout.Slot enterSlot =
					enterSlotRaw != null && enterSlotRaw.kind() == AttributeLayout.SLOT_BOOL
							&& inlineAgentClass != null && typedSelfSlot >= 0
									? resolveInlineSlot(ownerClass, enterSlotRaw.kind(), enterSlotRaw.typedIndex(),
											enterSlotRaw.bitIndex())
									: null;

			if (curSlot != null) {
				final Label curSlow = cb.newLabel();
				final Label curDone = cb.newLabel();
				cb.aload(typedSelfSlot);
				cb.loadConstant(curSlot.bitIndex());
				cb.invokevirtual(inlineAgentBase, "isSlotInitialized", MethodTypeDesc.of(CD_boolean, CD_int));
				cb.ifeq(curSlow);
				cb.aload(typedSelfSlot);
				cb.getfield(inlineAgentClass, "_o" + curSlot.typedIndex(), CD_Object);
				cb.dup();
				cb.instanceOf(CD_String);
				final Label notStr = cb.newLabel();
				cb.ifeq(notStr);
				cb.checkcast(CD_String);
				cb.goto_(curDone);
				cb.labelBinding(notStr);
				cb.pop();
				cb.aconst_null();
				cb.goto_(curDone);
				cb.labelBinding(curSlow);
				cb.aload(SCOPE_SLOT);
				cb.aload(agentSlot);
				cb.invokestatic(CD_RUNTIME, "fsmGetCurrentState", MTD_FSM_GET_STATE);
				cb.labelBinding(curDone);
			} else {
				cb.aload(SCOPE_SLOT);
				cb.aload(agentSlot);
				cb.invokestatic(CD_RUNTIME, "fsmGetCurrentState", MTD_FSM_GET_STATE);
			}
			cb.dup();
			cb.astore(stNameSlot);
			cb.ifnull(afterBody);

			for (final CompiledFsmState st : states) {
				final Label matched = cb.newLabel();
				final Label nextState = cb.newLabel();
				// Fast path for interned/constant-pool state name references before falling back to String.equals.
				cb.loadConstant(st.name());
				cb.aload(stNameSlot);
				cb.if_acmpeq(matched);
				cb.loadConstant(st.name());
				cb.aload(stNameSlot);
				cb.invokevirtual(CD_String, "equals", MTD_STR_EQUALS);
				cb.ifeq(nextState);
				cb.labelBinding(matched);

				if (st.fallbackWholeState()) {
					cb.aload(SCOPE_SLOT);
					emitLoadConst(cb, st.stateStmt(), CD_ISTMT);
					cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
					cb.pop();
				} else {
					// 1. Optional enter block on state entry
					final Label afterEnter = cb.newLabel();
					if (enterSlot != null) {
						final Label enterSlow = cb.newLabel();
						final Label enterReady = cb.newLabel();
						cb.aload(typedSelfSlot);
						cb.loadConstant(enterSlot.bitIndex());
						cb.invokevirtual(inlineAgentBase, "isSlotInitialized", MethodTypeDesc.of(CD_boolean, CD_int));
						cb.ifeq(enterSlow);
						cb.aload(typedSelfSlot);
						cb.getfield(inlineAgentClass, "_b" + enterSlot.typedIndex(), CD_boolean);
						cb.goto_(enterReady);
						cb.labelBinding(enterSlow);
						cb.aload(SCOPE_SLOT);
						cb.aload(agentSlot);
						cb.invokestatic(CD_RUNTIME, "fsmIsEnter", MTD_FSM_IS_ENTER);
						cb.labelBinding(enterReady);
					} else {
						cb.aload(SCOPE_SLOT);
						cb.aload(agentSlot);
						cb.invokestatic(CD_RUNTIME, "fsmIsEnter", MTD_FSM_IS_ENTER);
					}
					cb.ifeq(afterEnter);
					if (st.enterHasCommands()) {
						emitStepSubSequence(cb, st.enterStmt(), st.compiledEnter(), st.enterNeedsFrame(), afterBody);
						emitDeadOrInterruptedJump(cb, agentSlot, afterBody);
					}
					if (enterSlot != null) {
						cb.aload(typedSelfSlot);
						cb.iconst_0();
						cb.putfield(inlineAgentClass, "_b" + enterSlot.typedIndex(), CD_boolean);
						cb.aload(typedSelfSlot);
						cb.loadConstant(enterSlot.bitIndex());
						cb.invokevirtual(inlineAgentBase, "markSlotInitialized", MethodTypeDesc.of(CD_void, CD_int));
					} else {
						cb.aload(SCOPE_SLOT);
						cb.aload(agentSlot);
						cb.invokestatic(CD_RUNTIME, "fsmClearEnter", MTD_FSM_CLEAR_ENTER);
					}
					cb.labelBinding(afterEnter);

					// 2. State body
					if (st.bodyHasCommands()) {
						emitStepSubSequence(cb, st.stateStmt(), st.compiledBody(), st.bodyNeedsFrame(), afterBody);
						emitDeadOrInterruptedJump(cb, agentSlot, afterBody);
					}

					// 3. Inline transition when: guards + exit + transition body + state switch
					for (final CompiledFsmTransition tr : st.transitions()) {
						final Label nextTrans = cb.newLabel();
						if (tr.whenExpr() != null) {
							emitExprAs(cb, tr.whenExpr(), JvmKind.BOOL);
							cb.ifeq(nextTrans);
						}
						if (st.exitHasCommands()) {
							emitStepSubSequence(cb, st.exitStmt(), st.compiledExit(), st.exitNeedsFrame(), afterBody);
							emitDeadOrInterruptedJump(cb, agentSlot, afterBody);
						}
						if (tr.hasCommands()) {
							emitStepSubSequence(cb, tr.transStmt(), tr.compiledBody(), tr.needsFrame(), afterBody);
							emitDeadOrInterruptedJump(cb, agentSlot, afterBody);
						}
						if (tr.validTarget()) {
							if (!notifyStateListeners && curSlot != null && enterSlot != null) {
								// Self-transition is a no-op (matches fsmSetNextState's nextState.equals(cur) check).
								if (!st.name().equals(tr.targetName())) {
									cb.aload(agentSlot);
									cb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
									cb.ifne(afterBody);
									cb.aload(typedSelfSlot);
									cb.iconst_1();
									cb.putfield(inlineAgentClass, "_b" + enterSlot.typedIndex(), CD_boolean);
									cb.aload(typedSelfSlot);
									cb.loadConstant(enterSlot.bitIndex());
									cb.invokevirtual(inlineAgentBase, "markSlotInitialized",
											MethodTypeDesc.of(CD_void, CD_int));
									cb.aload(typedSelfSlot);
									cb.loadConstant(tr.targetName());
									cb.putfield(inlineAgentClass, "_o" + curSlot.typedIndex(), CD_Object);
									cb.aload(typedSelfSlot);
									cb.loadConstant(curSlot.bitIndex());
									cb.invokevirtual(inlineAgentBase, "markSlotInitialized",
											MethodTypeDesc.of(CD_void, CD_int));
								}
							} else {
								cb.aload(SCOPE_SLOT);
								cb.aload(agentSlot);
								cb.loadConstant(tr.targetName());
								if (notifyStateListeners) { cb.iconst_1(); } else { cb.iconst_0(); }
								cb.invokestatic(CD_RUNTIME, "fsmSetNextState", MTD_FSM_SET_STATE);
							}
						}
						cb.goto_(afterBody);
						cb.labelBinding(nextTrans);
					}
				}
				cb.goto_(afterBody);
				cb.labelBinding(nextState);
			}
		}

		private void emitStepSubSequence(final CodeBuilder cb, final IStatement stmt, final ICompiledStatement cs,
				final boolean needsFrame, final Label afterBody) {
			invalidateSlotCache();
			if (cs != null) {
				cb.aload(SCOPE_SLOT);
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, cs, CD_COMPILED_STMT);
				emitLoadConst(cb, stmt, CD_ISTMT);
				cb.invokestatic(CD_RUNTIME, needsFrame ? "execFramedCompiled" : "execReflexCompiled",
						MTD_EXEC_REFLEX_COMPILED);
			} else {
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, stmt, CD_ISTMT);
				cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
				cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
				cb.ifne(afterBody);
			}
			invalidateSlotCache();
		}

		private void emitDeadOrInterruptedJump(final CodeBuilder cb, final int agentSlot, final Label afterBody) {
			cb.aload(agentSlot);
			cb.invokeinterface(CD_IAGENT, "dead", MTD_AGENT_DEAD);
			cb.ifne(afterBody);
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifne(afterBody);
		}

		private void emitSpeciesVarUpdate(final CodeBuilder cb, final IVariable v, final IExpression<?> updateExpr) {
			final byte sk = v.getSlotKind();
			if (soaActive && !v.hasChangeListeners()) {
				final IExpression<?> soaMinExpr = v.getMinExpression();
				final IExpression<?> soaMaxExpr = v.getMaxExpression();
				final boolean constBounds = (soaMinExpr == null || soaMinExpr.isConst())
						&& (soaMaxExpr == null || soaMaxExpr.isConst());
				if (IKeyword.GRID_VALUE.equals(v.getName()) && soaGridValueSlot >= 0 && constBounds) {
					final int tmp = allocLocal(JvmKind.DOUBLE);
					emitExprAs(cb, updateExpr, JvmKind.DOUBLE);
					if (soaMinExpr != null && soaMaxExpr != null) {
						emitExprAs(cb, soaMinExpr, JvmKind.DOUBLE);
						emitExprAs(cb, soaMaxExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDouble", MTD_CLAMP_DDD);
					} else if (soaMinExpr != null) {
						emitExprAs(cb, soaMinExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDoubleMin", MTD_DD_D);
					} else if (soaMaxExpr != null) {
						emitExprAs(cb, soaMaxExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDoubleMax", MTD_DD_D);
					}
					cb.dstore(tmp);
					cb.aload(soaGridValueSlot);
					cb.iload(soaIdxSlot);
					cb.dload(tmp);
					cb.dastore();
					return;
				}
				if (IKeyword.COLOR.equals(v.getName()) && soaPixelsSlot >= 0) {
					final int tmp = allocLocal(JvmKind.REF);
					emitExprAs(cb, updateExpr, JvmKind.REF);
					cb.astore(tmp);
					cb.aload(soaPixelsSlot);
					cb.iload(soaIdxSlot);
					cb.aload(SCOPE_SLOT);
					cb.aload(tmp);
					cb.invokestatic(CD_RUNTIME, "colorToRgb", MTD_COLOR_TO_RGB);
					cb.iastore();
					return;
				}
			}
			if (v.isDirectSlotWritable() && sk != AttributeLayout.SLOT_NONE) {
				final int idx = v.getSlotIndex();
				final int bit = v.getSlotBitIndex();
				if (emitInlinePrimitiveUpdate(cb, v, updateExpr)) return;
				if (soaActive && soaColSlot(sk, idx) >= 0) {
					final JvmKind kind = switch (sk) {
						case AttributeLayout.SLOT_INT -> JvmKind.INT;
						case AttributeLayout.SLOT_DOUBLE -> JvmKind.DOUBLE;
						case AttributeLayout.SLOT_BOOL -> JvmKind.BOOL;
						default -> JvmKind.REF;
					};
					final LocalSlot valSlot = new LocalSlot(allocLocal(kind), kind);
					emitExprAs(cb, updateExpr, kind);
					if (sk == AttributeLayout.SLOT_OBJECT && !canSkipObjectCast(v.getType(), updateExpr)) {
						final int rawTmp = allocLocal(JvmKind.REF);
						cb.astore(rawTmp);
						cb.aload(SCOPE_SLOT);
						emitLoadConst(cb, v.getType(), CD_ITYPE);
						cb.aload(rawTmp);
						cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
					}
					storeLocal(cb, valSlot);
					emitSoaSlotPut(cb, sk, idx, bit, valSlot);
					return;
				}
				switch (sk) {
					case AttributeLayout.SLOT_INT -> {
						final int tmp = allocLocal(JvmKind.INT);
						emitExprAs(cb, updateExpr, JvmKind.INT);
						cb.istore(tmp);
						cb.aload(SCOPE_SLOT);
						cb.aload(SELF_SLOT);
						cb.loadConstant(idx);
						cb.loadConstant(bit);
						cb.iload(tmp);
						emitLoadConst(cb, v, CD_IVARIABLE);
						cb.invokestatic(CD_RUNTIME, "writeVarIntSlot", MTD_WRITE_VAR_INT);
						invalidateSelfSlot(sk, idx);
						return;
					}
					case AttributeLayout.SLOT_DOUBLE -> {
						final int tmp = allocLocal(JvmKind.DOUBLE);
						emitExprAs(cb, updateExpr, JvmKind.DOUBLE);
						cb.dstore(tmp);
						cb.aload(SCOPE_SLOT);
						cb.aload(SELF_SLOT);
						cb.loadConstant(idx);
						cb.loadConstant(bit);
						cb.dload(tmp);
						emitLoadConst(cb, v, CD_IVARIABLE);
						cb.invokestatic(CD_RUNTIME, "writeVarDoubleSlot", MTD_WRITE_VAR_DOUBLE);
						invalidateSelfSlot(sk, idx);
						return;
					}
					case AttributeLayout.SLOT_BOOL -> {
						final int tmp = allocLocal(JvmKind.BOOL);
						emitExprAs(cb, updateExpr, JvmKind.BOOL);
						cb.istore(tmp);
						cb.aload(SCOPE_SLOT);
						cb.aload(SELF_SLOT);
						cb.loadConstant(idx);
						cb.loadConstant(bit);
						cb.iload(tmp);
						emitLoadConst(cb, v, CD_IVARIABLE);
						cb.invokestatic(CD_RUNTIME, "writeVarBoolSlot", MTD_WRITE_VAR_BOOL);
						invalidateSelfSlot(sk, idx);
						return;
					}
					case AttributeLayout.SLOT_OBJECT -> {
						final int tmp = allocLocal(JvmKind.REF);
						emitExprAs(cb, updateExpr, JvmKind.REF);
						cb.astore(tmp);
						cb.aload(SCOPE_SLOT);
						cb.aload(SELF_SLOT);
						cb.loadConstant(idx);
						cb.loadConstant(bit);
						cb.aload(tmp);
						emitLoadConst(cb, v.getType(), CD_ITYPE);
						emitLoadConst(cb, v, CD_IVARIABLE);
						cb.invokestatic(CD_RUNTIME, "writeVarObjSlot", MTD_WRITE_VAR_OBJ);
						invalidateSelfSlot(sk, idx);
						return;
					}
					default -> {}
				}
			}

			if (v.isInlineClampedSlotWritable()) {
				final int idx = v.getSlotIndex();
				final int bit = v.getSlotBitIndex();
				final IExpression<?> minExpr = v.getMinExpression();
				final IExpression<?> maxExpr = v.getMaxExpression();
				if (sk == AttributeLayout.SLOT_INT) {
					final int tmp = allocLocal(JvmKind.INT);
					emitExprAs(cb, updateExpr, JvmKind.INT);
					if (minExpr != null && maxExpr != null) {
						emitExprAs(cb, minExpr, JvmKind.INT);
						emitExprAs(cb, maxExpr, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "clampInt", MTD_CLAMP_III);
					} else if (minExpr != null) {
						emitExprAs(cb, minExpr, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "clampIntMin", MTD_II_I);
					} else if (maxExpr != null) {
						emitExprAs(cb, maxExpr, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "clampIntMax", MTD_II_I);
					}
					cb.istore(tmp);
					if (soaActive && soaColSlot(sk, idx) >= 0) {
						emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.INT));
						return;
					}
					if (resolveInlineSlot(ownerClass, sk, idx, bit) != null) {
						emitDirectSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.INT));
						invalidateSelfSlot(sk, idx);
						return;
					}
					cb.aload(SCOPE_SLOT);
					cb.aload(SELF_SLOT);
					cb.loadConstant(idx);
					cb.loadConstant(bit);
					cb.iload(tmp);
					emitLoadConst(cb, v, CD_IVARIABLE);
					cb.invokestatic(CD_RUNTIME, "writeVarIntSlot", MTD_WRITE_VAR_INT);
					invalidateSelfSlot(sk, idx);
					return;
				}
				if (sk == AttributeLayout.SLOT_DOUBLE) {
					final int tmp = allocLocal(JvmKind.DOUBLE);
					emitExprAs(cb, updateExpr, JvmKind.DOUBLE);
					if (minExpr != null && maxExpr != null) {
						emitExprAs(cb, minExpr, JvmKind.DOUBLE);
						emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDouble", MTD_CLAMP_DDD);
					} else if (minExpr != null) {
						emitExprAs(cb, minExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDoubleMin", MTD_DD_D);
					} else if (maxExpr != null) {
						emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "clampDoubleMax", MTD_DD_D);
					}
					cb.dstore(tmp);
					if (soaActive && soaColSlot(sk, idx) >= 0) {
						emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.DOUBLE));
						return;
					}
					if (resolveInlineSlot(ownerClass, sk, idx, bit) != null) {
						emitDirectSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.DOUBLE));
						invalidateSelfSlot(sk, idx);
						return;
					}
					cb.aload(SCOPE_SLOT);
					cb.aload(SELF_SLOT);
					cb.loadConstant(idx);
					cb.loadConstant(bit);
					cb.dload(tmp);
					emitLoadConst(cb, v, CD_IVARIABLE);
					cb.invokestatic(CD_RUNTIME, "writeVarDoubleSlot", MTD_WRITE_VAR_DOUBLE);
					invalidateSelfSlot(sk, idx);
					return;
				}
			}

			// Custom setter (e.g. GridSkill.setColor), on_change listener, among:, or non-primitive range:
			// still evaluate updateExpr in compiled bytecode and write through v.setVal.
			final int tmp = allocLocal(JvmKind.REF);
			emitExprAs(cb, updateExpr, JvmKind.REF);
			cb.astore(tmp);
			cb.aload(SCOPE_SLOT);
			cb.aload(SELF_SLOT);
			cb.aload(tmp);
			emitLoadConst(cb, v, CD_IVARIABLE);
			cb.invokestatic(CD_RUNTIME, "writeVarFallback", MTD_WRITE_VAR_FB);
			invalidateSlotCache();
		}

		private boolean emitInlinePrimitiveUpdate(final CodeBuilder cb, final IVariable variable,
				final IExpression<?> updateExpr) {
			if (inlineAgentClass == null || typedSelfSlot < 0) return false;
			final AttributeLayout.Slot slot = ownerClass.getAttributeLayout().get(variable.getName());
			if (slot == null || slot.kind() != variable.getSlotKind() || slot.typedIndex() != variable.getSlotIndex()
					|| slot.bitIndex() != variable.getSlotBitIndex()) return false;
			final byte sk = slot.kind();
			final JvmKind kind;
			switch (sk) {
				case AttributeLayout.SLOT_INT -> kind = JvmKind.INT;
				case AttributeLayout.SLOT_DOUBLE -> kind = JvmKind.DOUBLE;
				case AttributeLayout.SLOT_BOOL -> kind = JvmKind.BOOL;
				case AttributeLayout.SLOT_OBJECT -> kind = JvmKind.REF;
				default -> { return false; }
			}
			final LocalSlot value = new LocalSlot(allocLocal(kind), kind);
			emitExprAs(cb, updateExpr, kind);
			if (sk == AttributeLayout.SLOT_OBJECT && !canSkipObjectCast(variable.getType(), updateExpr)) {
				final int rawTmp = allocLocal(JvmKind.REF);
				cb.astore(rawTmp);
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, variable.getType(), CD_ITYPE);
				cb.aload(rawTmp);
				cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
			}
			storeLocal(cb, value);
			emitDirectSlotPut(cb, sk, slot.typedIndex(), slot.bitIndex(), value);
			invalidateSelfSlot(sk, slot.typedIndex());
			return true;
		}

		/**
		 * Hoists the enclosing {@link ISimulationAgent} into a local slot; when {@code checkSelfIsSim} is true and
		 * {@code ownerClass == modelSpecies}, checks {@code self instanceof ISimulationAgent} first to avoid walking
		 * {@code ExecutionScope.agentStack}.
		 */
		private int emitHoistSimulation(final CodeBuilder cb, final boolean checkSelfIsSim) {
			final int simSlot = allocLocal(JvmKind.REF);
			if (checkSelfIsSim && ownerClass == modelSpecies && SELF_SLOT >= 0) {
				final Label callScope = cb.newLabel();
				final Label gotSim = cb.newLabel();
				cb.aload(SELF_SLOT);
				cb.instanceOf(CD_ISIM_AGENT);
				cb.ifeq(callScope);
				cb.aload(SELF_SLOT);
				cb.checkcast(CD_ISIM_AGENT);
				cb.goto_(gotSim);
				cb.labelBinding(callScope);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
				cb.labelBinding(gotSim);
				cb.astore(simSlot);
			} else {
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
				cb.astore(simSlot);
			}
			return simSlot;
		}

		/** Emits a root compiled expression, hoisting {@code sim} once when global reads occur inside it. */
		void emitRootExprAs(final CodeBuilder cb, final IExpression<?> expr, final JvmKind targetKind) {
			final int prevSimSlot = this.hoistedSimSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& exprUsesGlobalSlot(expr, modelSpecies)) {
				this.hoistedSimSlot = emitHoistSimulation(cb, true);
			}
			try {
				emitExprAs(cb, expr, targetKind);
			} finally {
				this.hoistedSimSlot = prevSimSlot;
			}
		}

		void emitSequenceBody(final CodeBuilder cb, final IStatement[] commands) {
			cb.aconst_null();
			cb.astore(LAST_RESULT_SLOT);
			// Initialize every declared JVM local slot to a valid default so StackMapTable frames stay well-typed
			// across all control-flow branches.
			for (final LocalSlot slot : jvmLocals.values()) {
				switch (slot.kind) {
					case INT, BOOL -> {
						cb.iconst_0();
						cb.istore(slot.index);
					}
					case DOUBLE -> {
						cb.dconst_0();
						cb.dstore(slot.index);
					}
					case REF -> {
						cb.aconst_null();
						cb.astore(slot.index);
					}
				}
			}
			final int prevSimSlot = this.hoistedSimSlot;
			final int prevMaSlot = this.selfMinimalAgentSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& stmtsUseGlobalSlot(commands, modelSpecies)) {
				this.hoistedSimSlot = emitHoistSimulation(cb, true);
			}
			if (prevMaSlot < 0 && ownerClass instanceof ISpecies && inlineAgentClass == null
					&& !selfKnownMinimalAgent) {
				final int maSlot = allocLocal(JvmKind.REF);
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, ownerClass, CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "matchMinimalAgent", MTD_MATCH_MA);
				cb.astore(maSlot);
				this.selfMinimalAgentSlot = maSlot;
			}
			try {
				emitStatements(cb, commands, true);
			} finally {
				this.hoistedSimSlot = prevSimSlot;
				this.selfMinimalAgentSlot = prevMaSlot;
			}
			cb.aload(LAST_RESULT_SLOT);
			cb.areturn();
		}

		void emitDirectActionBody(final CodeBuilder cb, final IStatement[] commands, final String[] formalNames,
				final JvmKind[] formalKinds, final int[] paramSlots) {
			cb.aconst_null();
			cb.astore(LAST_RESULT_SLOT);
			// Initialize only non-parameter local slots (parameter slots already hold caller-supplied arguments).
			for (final Map.Entry<String, LocalSlot> entry : jvmLocals.entrySet()) {
				if (paramLocalNames.contains(entry.getKey())) { continue; }
				final LocalSlot slot = entry.getValue();
				switch (slot.kind) {
					case INT, BOOL -> {
						cb.iconst_0();
						cb.istore(slot.index);
					}
					case DOUBLE -> {
						cb.dconst_0();
						cb.dstore(slot.index);
					}
					case REF -> {
						cb.aconst_null();
						cb.astore(slot.index);
					}
				}
			}
			final int prevMaSlot = this.selfMinimalAgentSlot;
			if (prevMaSlot < 0 && ownerClass instanceof ISpecies && inlineAgentClass == null
					&& !selfKnownMinimalAgent) {
				final int maSlot = allocLocal(JvmKind.REF);
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, ownerClass, CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "matchMinimalAgent", MTD_MATCH_MA);
				cb.astore(maSlot);
				this.selfMinimalAgentSlot = maSlot;
			}
			try {
			if (actionNeedsFrame) {
				actionExitLabel = cb.newLabel();
				actionRetSlot = allocLocal(actionReturnKind);
				final LocalSlot retSlot = new LocalSlot(actionRetSlot, actionReturnKind);
				switch (actionReturnKind) {
					case INT, BOOL -> {
						cb.iconst_0();
						cb.istore(actionRetSlot);
					}
					case DOUBLE -> {
						cb.dconst_0();
						cb.dstore(actionRetSlot);
					}
					case REF -> {
						cb.aconst_null();
						cb.astore(actionRetSlot);
					}
				}
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, directAction, CD_ISYM);
				cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_SYM);
				// Seed escaped formal parameters into the freshly pushed ExecutionContext frame.
				for (int i = 0; i < formalNames.length; i++) {
					if (!paramLocalNames.contains(formalNames[i])) {
						cb.aload(SCOPE_SLOT);
						cb.loadConstant(formalNames[i]);
						loadLocal(cb, new LocalSlot(paramSlots[i], formalKinds[i]));
						convertKind(cb, formalKinds[i], JvmKind.REF);
						cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
					}
				}
				final int exSlot = allocLocal(JvmKind.REF);
				cb.trying(tryCb -> {
					emitStatements(tryCb, commands, true);
					tryCb.aload(LAST_RESULT_SLOT);
					convertKind(tryCb, JvmKind.REF, actionReturnKind);
					storeLocal(tryCb, retSlot);
					tryCb.goto_(actionExitLabel);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.invokeinterface(CD_ISCOPE, "getAndClearReturnStatus", MTD_GET_CLEAR_FLOW);
					handlerCb.pop();
					handlerCb.aload(SCOPE_SLOT);
					emitLoadConst(handlerCb, directAction, CD_ISYM);
					handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
				cb.labelBinding(actionExitLabel);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "getAndClearReturnStatus", MTD_GET_CLEAR_FLOW);
				cb.pop();
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, directAction, CD_ISYM);
				cb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
				loadLocal(cb, retSlot);
				emitTypedReturn(cb, actionReturnKind);
			} else {
				emitStatements(cb, commands, true);
				switch (actionReturnKind) {
					case INT, BOOL -> {
						cb.iconst_0();
						cb.ireturn();
					}
					case DOUBLE -> {
						cb.dconst_0();
						cb.dreturn();
					}
					case REF -> {
						cb.aload(LAST_RESULT_SLOT);
						cb.areturn();
					}
				}
			}
			} finally {
				this.selfMinimalAgentSlot = prevMaSlot;
			}
		}

		private void emitStatements(final CodeBuilder cb, final IStatement[] commands, final boolean needResult) {
			if (commands == null || commands.length == 0) return;
			if (inOutlinedMethod && inlineDepth == 0 && commands.length >= 2
					&& estimateStmtsBytes(commands) > OUTLINE_TARGET_BYTES) {
				final List<IStatement[]> groups = partitionStatements(commands);
				if (groups.size() >= 2) {
					for (int g = 0; g < groups.size(); g++) {
						final IStatement[] grp = groups.get(g);
						final boolean grpNeedResult = needResult && g == groups.size() - 1;
						if (grp.length >= 2 || estimateStmtsBytes(grp) >= OUTLINE_MIN_CHUNK_BYTES) {
							emitChunkCall(cb, grp, grpNeedResult);
						} else {
							for (int i = 0; i < grp.length; i++) {
								final IStatement stmt = grp[i];
								if (stmt == null) { continue; }
								final boolean isLast = grpNeedResult && i == grp.length - 1;
								final int slotMark = nextLocalSlot;
								emitStatement(cb, stmt, isLast);
								nextLocalSlot = minLiveSlotAfter(slotMark);
							}
						}
					}
					return;
				}
			}
			for (int i = 0; i < commands.length; i++) {
				final IStatement stmt = commands[i];
				if (stmt == null) { continue; }
				final boolean isLast = needResult && i == commands.length - 1;
				final int slotMark = nextLocalSlot;
				emitStatement(cb, stmt, isLast);
				nextLocalSlot = minLiveSlotAfter(slotMark);
			}
		}

		// ---------------------------------------------------------------------
		// Huge-method chunk outlining (> 6,500 B -> < 4 KB per method for C2 JIT)
		// ---------------------------------------------------------------------

		private void declareOutlineFields(final ClassBuilder clb, final boolean includeRetVal) {
			clb.withMethodBody(INIT_NAME, MTD_void, ClassFile.ACC_PUBLIC, cb -> {
				cb.aload(0);
				cb.invokespecial(CD_Object, INIT_NAME, MTD_void);
				cb.return_();
			});
			for (final Map.Entry<String, JvmKind> entry : outlineLocalFields.entrySet()) {
				clb.withField(entry.getKey(), classDescFor(entry.getValue()), ClassFile.ACC_PRIVATE);
			}
			clb.withField("_lastResult", CD_Object, ClassFile.ACC_PRIVATE);
			clb.withField("_returned", CD_boolean, ClassFile.ACC_PRIVATE);
			if (includeRetVal) {
				clb.withField("_retVal", classDescFor(actionReturnKind), ClassFile.ACC_PRIVATE);
			}
			if (hasOutlineMaField) {
				clb.withField("_ma", CD_MINIMAL_AGENT, ClassFile.ACC_PRIVATE);
			}
			if (hasOutlineSimField) {
				clb.withField("_sim", CD_ISIM_AGENT, ClassFile.ACC_PRIVATE);
			}
			// Reset all frame fields before returning a pooled frame instance to FrameCache so GC retains no
			// references and subsequent calls observe fresh default values.
			clb.withMethodBody("_reset", MTD_void, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL, cb -> {
				for (final Map.Entry<String, JvmKind> entry : outlineLocalFields.entrySet()) {
					cb.aload(0);
					switch (entry.getValue()) {
						case INT, BOOL -> cb.iconst_0();
						case DOUBLE -> cb.dconst_0();
						case REF -> cb.aconst_null();
					}
					cb.putfield(outlineClassDesc, entry.getKey(), classDescFor(entry.getValue()));
				}
				cb.aload(0);
				cb.aconst_null();
				cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
				cb.aload(0);
				cb.iconst_0();
				cb.putfield(outlineClassDesc, "_returned", CD_boolean);
				if (includeRetVal) {
					cb.aload(0);
					switch (actionReturnKind) {
						case INT, BOOL -> cb.iconst_0();
						case DOUBLE -> cb.dconst_0();
						case REF -> cb.aconst_null();
					}
					cb.putfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
				}
				if (hasOutlineMaField) {
					cb.aload(0);
					cb.aconst_null();
					cb.putfield(outlineClassDesc, "_ma", CD_MINIMAL_AGENT);
				}
				if (hasOutlineSimField) {
					cb.aload(0);
					cb.aconst_null();
					cb.putfield(outlineClassDesc, "_sim", CD_ISIM_AGENT);
				}
				cb.return_();
			});
		}

		void emitOutlinedDirectActionClass(final ClassBuilder clb, final MethodTypeDesc invokeMtd,
				final IStatement[] commands, final String[] formalNames, final JvmKind[] formalKinds,
				final int[] paramSlots) {
			this.outlineClassBuilder = clb;
			this.hasOutlineMaField = ownerClass instanceof ISpecies && inlineAgentClass == null && !selfKnownMinimalAgent;
			this.hasOutlineSimField = modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& stmtsUseGlobalSlot(commands, modelSpecies);
			declareOutlineFields(clb, true);
			final BytecodeRuntime.FrameCache frameCache = new BytecodeRuntime.FrameCache();

			int paramEnd = 2;
			for (int i = 0; i < formalNames.length; i++) {
				final int end = paramSlots[i] + formalKinds[i].slotWidth();
				if (end > paramEnd) { paramEnd = end; }
			}
			final int frameSlot = paramEnd;
			final int exSlot = paramEnd + 1;
			final int retSlot = paramEnd + 2;

			clb.withMethodBody("invoke", invokeMtd,
					ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL, cb -> {
						emitLoadConst(cb, frameCache, CD_FRAME_CACHE);
						cb.invokevirtual(CD_FRAME_CACHE, "borrow", MTD_FRAME_BORROW);
						cb.checkcast(outlineClassDesc);
						cb.astore(frameSlot);
						final Label haveFrame = cb.newLabel();
						cb.aload(frameSlot);
						cb.ifnonnull(haveFrame);
						cb.new_(outlineClassDesc);
						cb.dup();
						cb.invokespecial(outlineClassDesc, INIT_NAME, MTD_void);
						cb.astore(frameSlot);
						cb.labelBinding(haveFrame);
						// Copy formal parameters owned by jvmLocals into frame fields
						for (int i = 0; i < formalNames.length; i++) {
							if (paramLocalNames.contains(formalNames[i])) {
								final LocalSlot fs = jvmLocals.get(formalNames[i]);
								cb.aload(frameSlot);
								switch (formalKinds[i]) {
									case INT, BOOL -> cb.iload(paramSlots[i]);
									case DOUBLE -> cb.dload(paramSlots[i]);
									case REF -> cb.aload(paramSlots[i]);
								}
								cb.putfield(outlineClassDesc, fs.fieldName, classDescFor(fs.kind));
							}
						}
						if (hasOutlineMaField) {
							cb.aload(frameSlot);
							cb.aload(1);
							emitLoadConst(cb, ownerClass, CD_ICLASS);
							cb.invokestatic(CD_RUNTIME, "matchMinimalAgent", MTD_MATCH_MA);
							cb.putfield(outlineClassDesc, "_ma", CD_MINIMAL_AGENT);
						}
						if (hasOutlineSimField) {
							cb.aload(frameSlot);
							if (ownerClass == modelSpecies) {
								final Label callScope = cb.newLabel();
								final Label gotSim = cb.newLabel();
								cb.aload(1);
								cb.instanceOf(CD_ISIM_AGENT);
								cb.ifeq(callScope);
								cb.aload(1);
								cb.checkcast(CD_ISIM_AGENT);
								cb.goto_(gotSim);
								cb.labelBinding(callScope);
								cb.aload(0);
								cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
								cb.labelBinding(gotSim);
							} else {
								cb.aload(0);
								cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
							}
							cb.putfield(outlineClassDesc, "_sim", CD_ISIM_AGENT);
						}
						if (actionNeedsFrame) {
							final Label exitLabel = cb.newLabel();
							cb.aload(0);
							emitLoadConst(cb, directAction, CD_ISYM);
							cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_SYM);
							for (int i = 0; i < formalNames.length; i++) {
								if (!paramLocalNames.contains(formalNames[i])) {
									cb.aload(0);
									cb.loadConstant(formalNames[i]);
									switch (formalKinds[i]) {
										case INT, BOOL -> cb.iload(paramSlots[i]);
										case DOUBLE -> cb.dload(paramSlots[i]);
										case REF -> cb.aload(paramSlots[i]);
									}
									convertKind(cb, formalKinds[i], JvmKind.REF);
									cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
								}
							}
							cb.trying(tryCb -> {
								tryCb.aload(frameSlot);
								tryCb.aload(0);
								tryCb.aload(1);
								tryCb.invokevirtual(outlineClassDesc, "run", MTD_CHUNK_VOID);
								final Label alreadyRet = tryCb.newLabel();
								tryCb.aload(frameSlot);
								tryCb.getfield(outlineClassDesc, "_returned", CD_boolean);
								tryCb.ifne(alreadyRet);
								tryCb.aload(frameSlot);
								tryCb.aload(frameSlot);
								tryCb.getfield(outlineClassDesc, "_lastResult", CD_Object);
								convertKindInStatic(tryCb, 0, JvmKind.REF, actionReturnKind);
								tryCb.putfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
								tryCb.labelBinding(alreadyRet);
								tryCb.goto_(exitLabel);
							}, catchCb -> catchCb.catchingAll(handlerCb -> {
								handlerCb.astore(exSlot);
								handlerCb.aload(0);
								handlerCb.invokeinterface(CD_ISCOPE, "getAndClearReturnStatus", MTD_GET_CLEAR_FLOW);
								handlerCb.pop();
								handlerCb.aload(0);
								emitLoadConst(handlerCb, directAction, CD_ISYM);
								handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
								handlerCb.aload(frameSlot);
								handlerCb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
								emitLoadConst(handlerCb, frameCache, CD_FRAME_CACHE);
								handlerCb.aload(frameSlot);
								handlerCb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
								handlerCb.aload(exSlot);
								handlerCb.athrow();
							}));
							cb.labelBinding(exitLabel);
							cb.aload(0);
							cb.invokeinterface(CD_ISCOPE, "getAndClearReturnStatus", MTD_GET_CLEAR_FLOW);
							cb.pop();
							cb.aload(0);
							emitLoadConst(cb, directAction, CD_ISYM);
							cb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
							cb.aload(frameSlot);
							cb.getfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
							storeLocalSlotRaw(cb, retSlot, actionReturnKind);
							cb.aload(frameSlot);
							cb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
							emitLoadConst(cb, frameCache, CD_FRAME_CACHE);
							cb.aload(frameSlot);
							cb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
							loadLocalSlotRaw(cb, retSlot, actionReturnKind);
							emitTypedReturn(cb, actionReturnKind);
						} else {
							final Label exitLabel = cb.newLabel();
							cb.trying(tryCb -> {
								tryCb.aload(frameSlot);
								tryCb.aload(0);
								tryCb.aload(1);
								tryCb.invokevirtual(outlineClassDesc, "run", MTD_CHUNK_VOID);
								if (actionReturnKind == JvmKind.REF) {
									final Label useLast = tryCb.newLabel();
									final Label gotVal = tryCb.newLabel();
									tryCb.aload(frameSlot);
									tryCb.getfield(outlineClassDesc, "_returned", CD_boolean);
									tryCb.ifeq(useLast);
									tryCb.aload(frameSlot);
									tryCb.getfield(outlineClassDesc, "_retVal", CD_Object);
									tryCb.goto_(gotVal);
									tryCb.labelBinding(useLast);
									tryCb.aload(frameSlot);
									tryCb.getfield(outlineClassDesc, "_lastResult", CD_Object);
									tryCb.labelBinding(gotVal);
									tryCb.astore(retSlot);
								} else {
									tryCb.aload(frameSlot);
									tryCb.getfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
									storeLocalSlotRaw(tryCb, retSlot, actionReturnKind);
								}
								tryCb.goto_(exitLabel);
							}, catchCb -> catchCb.catchingAll(handlerCb -> {
								handlerCb.astore(exSlot);
								handlerCb.aload(frameSlot);
								handlerCb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
								emitLoadConst(handlerCb, frameCache, CD_FRAME_CACHE);
								handlerCb.aload(frameSlot);
								handlerCb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
								handlerCb.aload(exSlot);
								handlerCb.athrow();
							}));
							cb.labelBinding(exitLabel);
							cb.aload(frameSlot);
							cb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
							emitLoadConst(cb, frameCache, CD_FRAME_CACHE);
							cb.aload(frameSlot);
							cb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
							loadLocalSlotRaw(cb, retSlot, actionReturnKind);
							emitTypedReturn(cb, actionReturnKind);
						}
					});

			clb.withMethodBody("run", MTD_CHUNK_VOID, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL,
					cb -> emitOutlinedMethodBody(cb, commands, true, false, false));
			while (!pendingOutlinedMethods.isEmpty()) {
				pendingOutlinedMethods.poll().run();
			}
		}

		private static void storeLocalSlotRaw(final CodeBuilder cb, final int slot, final JvmKind kind) {
			switch (kind) {
				case INT, BOOL -> cb.istore(slot);
				case DOUBLE -> cb.dstore(slot);
				case REF -> cb.astore(slot);
			}
		}

		private static void loadLocalSlotRaw(final CodeBuilder cb, final int slot, final JvmKind kind) {
			switch (kind) {
				case INT, BOOL -> cb.iload(slot);
				case DOUBLE -> cb.dload(slot);
				case REF -> cb.aload(slot);
			}
		}

		void emitOutlinedSequenceClass(final ClassBuilder clb, final IStatement[] commands) {
			this.outlineClassBuilder = clb;
			this.hasOutlineMaField = ownerClass instanceof ISpecies && inlineAgentClass == null && !selfKnownMinimalAgent;
			this.hasOutlineSimField = modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& stmtsUseGlobalSlot(commands, modelSpecies);
			declareOutlineFields(clb, false);
			final BytecodeRuntime.FrameCache frameCache = new BytecodeRuntime.FrameCache();

			clb.withMethodBody("execute", MTD_EXEC, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, cb -> {
				emitLoadConst(cb, frameCache, CD_FRAME_CACHE);
				cb.invokevirtual(CD_FRAME_CACHE, "borrow", MTD_FRAME_BORROW);
				cb.checkcast(outlineClassDesc);
				cb.astore(3);
				final Label haveFrame = cb.newLabel();
				cb.aload(3);
				cb.ifnonnull(haveFrame);
				cb.new_(outlineClassDesc);
				cb.dup();
				cb.invokespecial(outlineClassDesc, INIT_NAME, MTD_void);
				cb.astore(3);
				cb.labelBinding(haveFrame);
				if (hasOutlineMaField) {
					cb.aload(3);
					cb.aload(2);
					emitLoadConst(cb, ownerClass, CD_ICLASS);
					cb.invokestatic(CD_RUNTIME, "matchMinimalAgent", MTD_MATCH_MA);
					cb.putfield(outlineClassDesc, "_ma", CD_MINIMAL_AGENT);
				}
				if (hasOutlineSimField) {
					cb.aload(3);
					if (ownerClass == modelSpecies) {
						final Label callScope = cb.newLabel();
						final Label gotSim = cb.newLabel();
						cb.aload(2);
						cb.instanceOf(CD_ISIM_AGENT);
						cb.ifeq(callScope);
						cb.aload(2);
						cb.checkcast(CD_ISIM_AGENT);
						cb.goto_(gotSim);
						cb.labelBinding(callScope);
						cb.aload(1);
						cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
						cb.labelBinding(gotSim);
					} else {
						cb.aload(1);
						cb.invokeinterface(CD_ISCOPE, "getSimulation", MTD_SCOPE_GET_SIM);
					}
					cb.putfield(outlineClassDesc, "_sim", CD_ISIM_AGENT);
				}
				final Label exitLabel = cb.newLabel();
				cb.trying(tryCb -> {
					tryCb.aload(3);
					tryCb.aload(1);
					tryCb.aload(2);
					tryCb.invokevirtual(outlineClassDesc, "run", MTD_CHUNK_VOID);
					tryCb.aload(3);
					tryCb.getfield(outlineClassDesc, "_lastResult", CD_Object);
					tryCb.astore(5);
					tryCb.goto_(exitLabel);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(4);
					handlerCb.aload(3);
					handlerCb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
					emitLoadConst(handlerCb, frameCache, CD_FRAME_CACHE);
					handlerCb.aload(3);
					handlerCb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
					handlerCb.aload(4);
					handlerCb.athrow();
				}));
				cb.labelBinding(exitLabel);
				cb.aload(3);
				cb.invokevirtual(outlineClassDesc, "_reset", MTD_void);
				emitLoadConst(cb, frameCache, CD_FRAME_CACHE);
				cb.aload(3);
				cb.invokevirtual(CD_FRAME_CACHE, "release", MTD_FRAME_RELEASE);
				cb.aload(5);
				cb.areturn();
			});

			clb.withMethodBody("run", MTD_CHUNK_VOID, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL,
					cb -> emitOutlinedMethodBody(cb, commands, true, false, false));
			while (!pendingOutlinedMethods.isEmpty()) {
				pendingOutlinedMethods.poll().run();
			}
		}

		/** Like {@link #convertKind} but using an explicit {@code scopeSlot} (used inside static outlined {@code invoke}). */
		private void convertKindInStatic(final CodeBuilder cb, final int scopeSlot, final JvmKind from,
				final JvmKind to) {
			if (from == to) return;
			if (from == JvmKind.REF) {
				cb.aload(scopeSlot);
				cb.swap();
				switch (to) {
					case INT -> cb.invokestatic(CD_RUNTIME, "toInt", MTD_TO_INT);
					case DOUBLE -> cb.invokestatic(CD_RUNTIME, "toDouble", MTD_TO_DOUBLE);
					case BOOL -> cb.invokestatic(CD_RUNTIME, "toBool", MTD_TO_BOOL);
					case REF -> {}
				}
				return;
			}
			convertKind(cb, from, to);
		}

		private void emitOutlinedMethodBody(final CodeBuilder cb, final IStatement[] commands, final boolean needResult,
				final boolean canBreak, final boolean canContinue) {
			this.inOutlinedMethod = true;
			this.chunkCanBreak = canBreak;
			this.chunkCanContinue = canContinue;
			this.loopStack.clear();
			this.activeBranchFrames.clear();
			this.eachStack.clear();
			this.activeStringBuilders.clear();
			this.bbSlotCache.clear();
			this.hoistedKeyHashSlots.clear();
			this.inlineDepth = 0;
			this.inlineReturnLabel = null;
			this.inlineReturnSlot = null;

			// Slot 0 = this (frame), 1 = scope, 2 = self, 3 = lastResult, [4 = _ma], [5 = _sim]
			int cursor = 4;
			cb.aload(0);
			cb.getfield(outlineClassDesc, "_lastResult", CD_Object);
			cb.astore(LAST_RESULT_SLOT);
			if (hasOutlineMaField) {
				this.selfMinimalAgentSlot = cursor++;
				cb.aload(0);
				cb.getfield(outlineClassDesc, "_ma", CD_MINIMAL_AGENT);
				cb.astore(this.selfMinimalAgentSlot);
			} else {
				this.selfMinimalAgentSlot = -1;
			}
			if (hasOutlineSimField) {
				this.hoistedSimSlot = cursor++;
				cb.aload(0);
				cb.getfield(outlineClassDesc, "_sim", CD_ISIM_AGENT);
				cb.astore(this.hoistedSimSlot);
			} else {
				this.hoistedSimSlot = -1;
			}
			this.nextLocalSlot = cursor;

			emitStatements(cb, commands, needResult);

			cb.aload(0);
			cb.aload(LAST_RESULT_SLOT);
			cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
			if (canBreak || canContinue) {
				cb.iconst_0();
				cb.ireturn();
			} else {
				cb.return_();
			}
		}

		private boolean hasContinueTarget() {
			for (final LoopContext loop : loopStack) {
				if (loop.continueLabel != null) return true;
			}
			return false;
		}

		private void emitOutlinedChunkReturn(final CodeBuilder cb, final int flowCode) {
			if (chunkCanBreak || chunkCanContinue) {
				cb.loadConstant(flowCode);
				cb.ireturn();
			} else {
				cb.return_();
			}
		}

		private void emitChunkCall(final CodeBuilder cb, final IStatement[] chunkCmds, final boolean needResult) {
			invalidateSlotCache();
			cb.aload(0);
			cb.aload(LAST_RESULT_SLOT);
			cb.putfield(outlineClassDesc, "_lastResult", CD_Object);

			final boolean childCanBreak = !loopStack.isEmpty() || chunkCanBreak;
			final boolean childCanContinue = hasContinueTarget() || chunkCanContinue;
			final boolean returnsFlow = childCanBreak || childCanContinue;
			final String chunkName = "chunk$" + (chunkCounter++);
			final MethodTypeDesc chunkMtd = returnsFlow ? MTD_CHUNK_INT : MTD_CHUNK_VOID;

			pendingOutlinedMethods.add(() -> outlineClassBuilder.withMethodBody(chunkName, chunkMtd,
					ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL,
					chunkCb -> emitOutlinedMethodBody(chunkCb, chunkCmds, needResult, childCanBreak,
							childCanContinue)));

			cb.aload(0);
			cb.aload(SCOPE_SLOT);
			cb.aload(SELF_SLOT);
			cb.invokevirtual(outlineClassDesc, chunkName, chunkMtd);

			if (!returnsFlow) {
				final Label cont = cb.newLabel();
				cb.aload(0);
				cb.getfield(outlineClassDesc, "_returned", CD_boolean);
				cb.ifeq(cont);
				emitPopBranchFrames(cb, activeBranchFrames.size());
				emitOutlinedChunkReturn(cb, 1);
				cb.labelBinding(cont);
			} else {
				final int flowSlot = allocLocal(JvmKind.INT);
				cb.istore(flowSlot);
				final Label flowOk = cb.newLabel();
				cb.iload(flowSlot);
				cb.ifeq(flowOk);
				// flow == 1: return / early exit
				final Label notRet = cb.newLabel();
				cb.iload(flowSlot);
				cb.iconst_1();
				cb.if_icmpne(notRet);
				emitPopBranchFrames(cb, activeBranchFrames.size());
				emitOutlinedChunkReturn(cb, 1);
				cb.labelBinding(notRet);
				// flow == 2: break
				if (childCanBreak) {
					final Label notBrk = cb.newLabel();
					cb.iload(flowSlot);
					cb.iconst_2();
					cb.if_icmpne(notBrk);
					final LoopContext loop = loopStack.peek();
					if (loop != null) {
						emitPopBranchFrames(cb, activeBranchFrames.size() - loop.branchFrameDepth);
						cb.goto_(loop.breakLabel);
					} else {
						emitPopBranchFrames(cb, activeBranchFrames.size());
						cb.iconst_2();
						cb.ireturn();
					}
					cb.labelBinding(notBrk);
				}
				// flow == 3: continue
				if (childCanContinue) {
					cb.iload(flowSlot);
					cb.iconst_3();
					cb.if_icmpne(flowOk);
					LoopContext contLoop = null;
					for (final LoopContext lc : loopStack) {
						if (lc.continueLabel != null) {
							contLoop = lc;
							break;
						}
					}
					if (contLoop != null) {
						emitPopBranchFrames(cb, activeBranchFrames.size() - contLoop.branchFrameDepth);
						cb.goto_(contLoop.continueLabel);
					} else {
						emitPopBranchFrames(cb, activeBranchFrames.size());
						cb.iconst_3();
						cb.ireturn();
					}
				}
				cb.labelBinding(flowOk);
			}

			if (needResult) {
				cb.aload(0);
				cb.getfield(outlineClassDesc, "_lastResult", CD_Object);
				cb.astore(LAST_RESULT_SLOT);
			}
		}

		private List<IStatement[]> partitionStatements(final IStatement[] commands) {
			final List<IStatement[]> groups = new ArrayList<>();
			final List<IStatement> cur = new ArrayList<>();
			int curBytes = 0;
			for (final IStatement s : commands) {
				if (s == null || s.getClass() == ArgStatement.class) { continue; }
				final int est = estimateStmtBytes(s);
				if (!cur.isEmpty() && curBytes + est > OUTLINE_TARGET_BYTES) {
					groups.add(cur.toArray(IStatement[]::new));
					cur.clear();
					curBytes = 0;
				}
				cur.add(s);
				curBytes += est;
			}
			if (!cur.isEmpty()) { groups.add(cur.toArray(IStatement[]::new)); }
			return groups;
		}

		private static int estimateStmtsBytes(final IStatement[] cmds) {
			if (cmds == null) return 0;
			int total = 0;
			for (final IStatement s : cmds) {
				if (s != null) { total += estimateStmtBytes(s); }
			}
			return total;
		}

		private static int estimateStmtBytes(final IStatement s) {
			if (s == null || s.getClass() == ArgStatement.class) return 0;
			final String kw = s.getKeyword();
			if (IKeyword.IF.equals(kw) && s instanceof AbstractStatementSequence ifSeq) {
				int est = 60 + estimateExprBytes(s.getFacet(IKeyword.CONDITION))
						+ estimateStmtsBytes(ifSeq.getCommands());
				final IStatement alt = BlockAnalyzer.findElseBranch(ifSeq);
				if (alt instanceof AbstractStatementSequence altSeq) {
					est += estimateStmtsBytes(altSeq.getCommands());
				} else if (alt != null) {
					est += 80;
				}
				return est;
			}
			if (IKeyword.LOOP.equals(kw) && s instanceof AbstractStatementSequence loopSeq) {
				return 180 + estimateStmtsBytes(loopSeq.getCommands());
			}
			if (s instanceof AbstractStatementSequence seq) {
				return 120 + estimateStmtsBytes(seq.getCommands());
			}
			// Simple statements (let/set/do/ask/add/put/remove/return/...): estimate from facets.
			int est = 90;
			final IExpression<?> val = s.getFacet(IKeyword.VALUE);
			if (val != null) { est += estimateExprBytes(val); }
			final IExpression<?> fn = s.getFacet(IInternalFacets.INTERNAL_FUNCTION);
			if (fn != null) { est += estimateExprBytes(fn); }
			return est;
		}

		private static int estimateExprBytes(final IExpression<?> expr) {
			if (expr == null) return 0;
			final int[] count = { 0 };
			expr.findAny(e -> {
				count[0]++;
				return count[0] > 400; // cap walk cost on huge expressions
			});
			return Math.max(20, count[0] * 30);
		}

		private void emitStatement(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			// ArgStatement carries compile-time metadata only and executes no runtime code (its
			// privateExecuteIn returns null). Emit the null last-result inline instead of an interpreted stub,
			// which would only pay a call to do nothing. Tested by exact class, never by instanceof: the sibling
			// placeholder subclass UserInputStatement overrides privateExecuteIn and is not a no-op.
			if (stmt.getClass() == ArgStatement.class) {
				if (needResult) {
					cb.aconst_null();
					cb.astore(LAST_RESULT_SLOT);
				}
				return;
			}
			final String kw = stmt.getKeyword();
			if (kw == null) {
				emitFallbackStatement(cb, stmt, "anonymous-statement");
				return;
			}
			switch (kw) {
				case IKeyword.LET -> emitAssign(cb, stmt, true, needResult);
				case IKeyword.SET -> emitAssign(cb, stmt, false, needResult);
				case IKeyword.IF -> emitIf(cb, stmt, needResult);
				case IKeyword.LOOP -> emitLoop(cb, stmt, needResult);
				case IKeyword.BREAK -> emitBreak(cb);
				case IKeyword.CONTINUE -> emitContinue(cb);
				case IKeyword.RETURN -> emitReturn(cb, stmt);
				case IKeyword.DO -> emitDo(cb, stmt, needResult);
				case IKeyword.ASK -> emitAsk(cb, stmt, needResult);
				case IKeyword.CREATE -> emitCreate(cb, stmt, needResult);
				case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> emitContainerMutation(cb, stmt, needResult);
				case IKeyword.TRY -> emitTry(cb, stmt, needResult);
				case IKeyword.SWITCH -> emitSwitch(cb, stmt, needResult);
				// Bare `die` (no IKeyword constant: parsed as a generic statement with keyword "die").
				// `do die` never reaches this switch: it goes through emitDo / the primitive-call path.
				case "die" -> emitDieStatement(cb, stmt, needResult);
				case IKeyword.DRAW -> emitDraw(cb, stmt, needResult);
				case IKeyword.WRITE -> emitWrite(cb, stmt, needResult);
				default -> emitFallbackStatement(cb, stmt, "keyword-" + kw);
			}
		}

		private void emitAssign(final CodeBuilder cb, final IStatement stmt, final boolean isLet,
				final boolean needResult) {
			final IExpression<?> nameExpr = stmt.getFacet(IKeyword.NAME);
			final IExpression<?> valExpr = stmt.getFacet(IKeyword.VALUE);
			if (!(nameExpr instanceof IVarExpression<?> varExpr)) {
				emitFallbackStatement(cb, stmt, "assignment-target-not-a-variable");
				return;
			}

			final IVarExpression.Category cat = varExpr.getCategory();
			if (cat == IVarExpression.Category.TEMP) {
				if (!isLet && activeStringBuilders.containsKey(varExpr.getName())) {
					final int sbSlot = activeStringBuilders.get(varExpr.getName());
					final List<IExpression<?>> appendParts = extractStringAppendParts(varExpr.getName(), valExpr);
					if (appendParts != null) {
						for (final IExpression<?> part : appendParts) { emitAppendToSb(cb, sbSlot, part); }
					} else {
						cb.aload(sbSlot);
						cb.iconst_0();
						cb.invokevirtual(CD_STRING_BUILDER, "setLength", MTD_SB_SET_LENGTH);
						if (valExpr != null && !isEmptyStringLiteral(valExpr)) {
							if (isStringPlusOp(valExpr)) {
								for (final IExpression<?> part : flattenStringPlusChain((IOperator<?>) valExpr)) {
									emitAppendToSb(cb, sbSlot, part);
								}
							} else {
								emitAppendToSb(cb, sbSlot, valExpr);
							}
						}
					}
					if (needResult) {
						cb.aconst_null();
						cb.astore(LAST_RESULT_SLOT);
					}
					return;
				}
				final LocalSlot slot = jvmLocals.get(varExpr.getName());
				if (slot != null) {
					if (valExpr == null) {
						emitDefaultForLocal(cb, varExpr.getGamlType(), slot);
					} else {
						emitExprAs(cb, valExpr, slot.kind);
						if (slot.kind == JvmKind.REF) {
							final IType<?> targetType = varExpr.getGamlType();
							if (targetType != null && targetType.id() != IType.NONE
									&& !targetType.equals(valExpr.getGamlType())) {
								final int tmp = allocLocal(JvmKind.REF);
								cb.astore(tmp);
								cb.aload(SCOPE_SLOT);
								emitLoadConst(cb, targetType, CD_ITYPE);
								cb.aload(tmp);
								cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
							}
						}
						storeLocal(cb, slot);
					}
					if (needResult) {
						loadLocal(cb, slot);
						convertKind(cb, slot.kind, JvmKind.REF);
						cb.astore(LAST_RESULT_SLOT);
					}
					return;
				}
				// Escaped or outer temp variable: delegate write to IVarExpression.setVal(scope, val, isLet)
				emitVarExprSetVal(cb, varExpr, valExpr, isLet, needResult);
				return;
			}

			if (!isLet && cat == IVarExpression.Category.AGENT && ownerClass != null) {
				final IVariable ivar = ownerClass.getVar(varExpr.getName());
				if (soaActive && ivar != null && !ivar.hasChangeListeners() && valExpr != null) {
					if (IKeyword.GRID_VALUE.equals(varExpr.getName()) && soaGridValueSlot >= 0) {
						final int tmp = allocLocal(JvmKind.DOUBLE);
						final IExpression<?> minExpr = ivar.getMinExpression();
						final IExpression<?> maxExpr = ivar.getMaxExpression();
						emitExprAs(cb, valExpr, JvmKind.DOUBLE);
						if (minExpr != null && maxExpr != null) {
							emitExprAs(cb, minExpr, JvmKind.DOUBLE);
							emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
							cb.invokestatic(CD_RUNTIME, "clampDouble", MTD_CLAMP_DDD);
						} else if (minExpr != null) {
							emitExprAs(cb, minExpr, JvmKind.DOUBLE);
							cb.invokestatic(CD_RUNTIME, "clampDoubleMin", MTD_DD_D);
						} else if (maxExpr != null) {
							emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
							cb.invokestatic(CD_RUNTIME, "clampDoubleMax", MTD_DD_D);
						}
						cb.dstore(tmp);
						cb.aload(soaGridValueSlot);
						cb.iload(soaIdxSlot);
						cb.dload(tmp);
						cb.dastore();
						if (needResult) {
							cb.dload(tmp);
							cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
							cb.astore(LAST_RESULT_SLOT);
						}
						return;
					}
					if (IKeyword.COLOR.equals(varExpr.getName()) && soaPixelsSlot >= 0) {
						final int tmp = allocLocal(JvmKind.REF);
						emitExprAs(cb, valExpr, JvmKind.REF);
						cb.astore(tmp);
						cb.aload(soaPixelsSlot);
						cb.iload(soaIdxSlot);
						cb.aload(SCOPE_SLOT);
						cb.aload(tmp);
						cb.invokestatic(CD_RUNTIME, "colorToRgb", MTD_COLOR_TO_RGB);
						cb.iastore();
						if (needResult) {
							cb.aload(tmp);
							cb.astore(LAST_RESULT_SLOT);
						}
						return;
					}
				}
				if (!soaActive && ownerClass instanceof ISpecies sp && sp.isGrid()
						&& IKeyword.COLOR.equals(varExpr.getName()) && valExpr != null
						&& ivar instanceof AttributeDeclaration ad && ad.isSimpleSetterWritable()) {
					final int tmp = allocLocal(JvmKind.REF);
					emitExprAs(cb, valExpr, JvmKind.REF);
					cb.astore(tmp);
					cb.aload(SCOPE_SLOT);
					cb.aload(SELF_SLOT);
					cb.aload(tmp);
					emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
					cb.invokestatic(CD_RUNTIME, "writeGridColor", MTD_WRITE_GRID_COLOR);
					invalidateSlotCache();
					if (needResult) {
						cb.aload(tmp);
						cb.astore(LAST_RESULT_SLOT);
					}
					return;
				}
				if (ivar != null && (ivar.isDirectSlotWritable() || ivar.isInlineClampedSlotWritable())) {
					final byte sk = ivar.getSlotKind();
					final int idx = ivar.getSlotIndex();
					final int bit = ivar.getSlotBitIndex();
					final boolean clamped = ivar.isInlineClampedSlotWritable();
					final IExpression<?> minExpr = clamped ? ivar.getMinExpression() : null;
					final IExpression<?> maxExpr = clamped ? ivar.getMaxExpression() : null;
					if (valExpr != null && sk != AttributeLayout.SLOT_NONE) {
						final boolean isSoa = soaActive && soaColSlot(sk, idx) >= 0;
						final boolean isInline = !isSoa && resolveInlineSlot(ownerClass, sk, idx, bit) != null;
						switch (sk) {
							case AttributeLayout.SLOT_INT -> {
								final int tmp = allocLocal(JvmKind.INT);
								emitExprAs(cb, valExpr, JvmKind.INT);
								if (minExpr != null && maxExpr != null) {
									emitExprAs(cb, minExpr, JvmKind.INT);
									emitExprAs(cb, maxExpr, JvmKind.INT);
									cb.invokestatic(CD_RUNTIME, "clampInt", MTD_CLAMP_III);
								} else if (minExpr != null) {
									emitExprAs(cb, minExpr, JvmKind.INT);
									cb.invokestatic(CD_RUNTIME, "clampIntMin", MTD_II_I);
								} else if (maxExpr != null) {
									emitExprAs(cb, maxExpr, JvmKind.INT);
									cb.invokestatic(CD_RUNTIME, "clampIntMax", MTD_II_I);
								}
								cb.istore(tmp);
								if (isSoa) {
									emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.INT));
								} else if (isInline) {
									final LocalSlot written = new LocalSlot(tmp, JvmKind.INT);
									emitDirectSlotPut(cb, sk, idx, bit, written);
									if (ownerClass == modelSpecies) {
										invalidateSelfSlot(sk, idx);
									} else if (bbSlotCache.size() < MAX_BB_SLOT_CACHE
											|| bbSlotCache.containsKey(selfSlotKey(sk, idx))) {
										bbSlotCache.put(selfSlotKey(sk, idx), written);
									}
								} else if (selfMinimalAgentSlot >= 0) {
									final Label fallback = cb.newLabel();
									final Label done = cb.newLabel();
									cb.aload(selfMinimalAgentSlot);
									cb.ifnull(fallback);
									cb.aload(selfMinimalAgentSlot);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									cb.invokevirtual(CD_MINIMAL_AGENT, "setIntSlot", MTD_MA_SET_INT_SLOT);
									cb.goto_(done);
									cb.labelBinding(fallback);
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeIntSlot", MTD_WRITE_INT_SLOT);
									cb.labelBinding(done);
									invalidateSlotCache();
								} else {
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeIntSlot", MTD_WRITE_INT_SLOT);
									invalidateSlotCache();
								}
								if (needResult) {
									cb.iload(tmp);
									cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_DOUBLE -> {
								final int tmp = allocLocal(JvmKind.DOUBLE);
								emitExprAs(cb, valExpr, JvmKind.DOUBLE);
								if (minExpr != null && maxExpr != null) {
									emitExprAs(cb, minExpr, JvmKind.DOUBLE);
									emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
									cb.invokestatic(CD_RUNTIME, "clampDouble", MTD_CLAMP_DDD);
								} else if (minExpr != null) {
									emitExprAs(cb, minExpr, JvmKind.DOUBLE);
									cb.invokestatic(CD_RUNTIME, "clampDoubleMin", MTD_DD_D);
								} else if (maxExpr != null) {
									emitExprAs(cb, maxExpr, JvmKind.DOUBLE);
									cb.invokestatic(CD_RUNTIME, "clampDoubleMax", MTD_DD_D);
								}
								cb.dstore(tmp);
								if (isSoa) {
									emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.DOUBLE));
								} else if (isInline) {
									final LocalSlot written = new LocalSlot(tmp, JvmKind.DOUBLE);
									emitDirectSlotPut(cb, sk, idx, bit, written);
									if (ownerClass == modelSpecies) {
										invalidateSelfSlot(sk, idx);
									} else if (bbSlotCache.size() < MAX_BB_SLOT_CACHE
											|| bbSlotCache.containsKey(selfSlotKey(sk, idx))) {
										bbSlotCache.put(selfSlotKey(sk, idx), written);
									}
								} else if (selfMinimalAgentSlot >= 0) {
									final Label fallback = cb.newLabel();
									final Label done = cb.newLabel();
									cb.aload(selfMinimalAgentSlot);
									cb.ifnull(fallback);
									cb.aload(selfMinimalAgentSlot);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.dload(tmp);
									cb.invokevirtual(CD_MINIMAL_AGENT, "setDoubleSlot", MTD_MA_SET_DOUBLE_SLOT);
									cb.goto_(done);
									cb.labelBinding(fallback);
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.dload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeDoubleSlot", MTD_WRITE_DOUBLE_SLOT);
									cb.labelBinding(done);
									invalidateSlotCache();
								} else {
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.dload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeDoubleSlot", MTD_WRITE_DOUBLE_SLOT);
									invalidateSlotCache();
								}
								if (needResult) {
									cb.dload(tmp);
									cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_BOOL -> {
								final int tmp = allocLocal(JvmKind.BOOL);
								emitExprAs(cb, valExpr, JvmKind.BOOL);
								cb.istore(tmp);
								if (isSoa) {
									emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(tmp, JvmKind.BOOL));
								} else if (isInline) {
									final LocalSlot written = new LocalSlot(tmp, JvmKind.BOOL);
									emitDirectSlotPut(cb, sk, idx, bit, written);
									if (ownerClass == modelSpecies) {
										invalidateSelfSlot(sk, idx);
									} else if (bbSlotCache.size() < MAX_BB_SLOT_CACHE
											|| bbSlotCache.containsKey(selfSlotKey(sk, idx))) {
										bbSlotCache.put(selfSlotKey(sk, idx), written);
									}
								} else if (selfMinimalAgentSlot >= 0) {
									final Label fallback = cb.newLabel();
									final Label done = cb.newLabel();
									cb.aload(selfMinimalAgentSlot);
									cb.ifnull(fallback);
									cb.aload(selfMinimalAgentSlot);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									cb.invokevirtual(CD_MINIMAL_AGENT, "setBoolSlot", MTD_MA_SET_BOOL_SLOT);
									cb.goto_(done);
									cb.labelBinding(fallback);
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeBoolSlot", MTD_WRITE_BOOL_SLOT);
									cb.labelBinding(done);
									invalidateSlotCache();
								} else {
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.iload(tmp);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeBoolSlot", MTD_WRITE_BOOL_SLOT);
									invalidateSlotCache();
								}
								if (needResult) {
									cb.iload(tmp);
									cb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_OBJECT -> {
								final int tmp = allocLocal(JvmKind.REF);
								emitExprAs(cb, valExpr, JvmKind.REF);
								cb.astore(tmp);
								final boolean skipCast = canSkipObjectCast(ivar.getType(), valExpr);
								if (isSoa || isInline) {
									final int castTmp;
									if (skipCast) {
										castTmp = tmp;
									} else {
										cb.aload(SCOPE_SLOT);
										emitLoadConst(cb, ivar.getType(), CD_ITYPE);
										cb.aload(tmp);
										cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
										castTmp = allocLocal(JvmKind.REF);
										cb.astore(castTmp);
									}
									if (isSoa) {
										emitSoaSlotPut(cb, sk, idx, bit, new LocalSlot(castTmp, JvmKind.REF));
									} else {
										final LocalSlot written = new LocalSlot(castTmp, JvmKind.REF);
										emitDirectSlotPut(cb, sk, idx, bit, written);
										if (ownerClass == modelSpecies) {
											invalidateSelfSlot(sk, idx);
										} else if (bbSlotCache.size() < MAX_BB_SLOT_CACHE
												|| bbSlotCache.containsKey(selfSlotKey(sk, idx))) {
											bbSlotCache.put(selfSlotKey(sk, idx), written);
										}
									}
									if (needResult) {
										cb.aload(castTmp);
										cb.astore(LAST_RESULT_SLOT);
									}
									return;
								}
								if (selfMinimalAgentSlot >= 0) {
									final Label fallback = cb.newLabel();
									final Label done = cb.newLabel();
									cb.aload(selfMinimalAgentSlot);
									cb.ifnull(fallback);
									final int castTmp;
									if (skipCast) {
										castTmp = tmp;
									} else {
										cb.aload(SCOPE_SLOT);
										emitLoadConst(cb, ivar.getType(), CD_ITYPE);
										cb.aload(tmp);
										cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
										castTmp = allocLocal(JvmKind.REF);
										cb.astore(castTmp);
									}
									cb.aload(selfMinimalAgentSlot);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.aload(castTmp);
									cb.invokevirtual(CD_MINIMAL_AGENT, "setObjSlot", MTD_MA_SET_OBJ_SLOT);
									cb.goto_(done);
									cb.labelBinding(fallback);
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.aload(tmp);
									emitLoadConst(cb, ivar.getType(), CD_ITYPE);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeObjSlot", MTD_WRITE_OBJ_SLOT);
									cb.labelBinding(done);
								} else {
									cb.aload(SCOPE_SLOT);
									cb.aload(SELF_SLOT);
									emitLoadConst(cb, ownerClass, CD_ICLASS);
									cb.loadConstant(idx);
									cb.loadConstant(bit);
									cb.aload(tmp);
									emitLoadConst(cb, ivar.getType(), CD_ITYPE);
									emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
									cb.invokestatic(CD_RUNTIME, "writeObjSlot", MTD_WRITE_OBJ_SLOT);
								}
								invalidateSlotCache();
								if (needResult) {
									cb.aload(tmp);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							default -> {}
						}
					}
				}
			}

			if (!isLet && cat == IVarExpression.Category.GLOBAL && modelSpecies != null) {
				final IVariable ivar = modelSpecies.getVar(varExpr.getName());
				if (ivar != null && ivar.isDirectSlotWritable() && valExpr != null) {
					final byte sk = ivar.getSlotKind();
					final int idx = ivar.getSlotIndex();
					final int bit = ivar.getSlotBitIndex();
					switch (sk) {
						case AttributeLayout.SLOT_INT -> {
							final int tmp = allocLocal(JvmKind.INT);
							emitExprAs(cb, valExpr, JvmKind.INT);
							cb.istore(tmp);
							cb.aload(SCOPE_SLOT);
							emitLoadConst(cb, modelSpecies, CD_ICLASS);
							cb.loadConstant(idx);
							cb.loadConstant(bit);
							cb.iload(tmp);
							emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
							cb.invokestatic(CD_RUNTIME, "writeGlobalInt", MTD_WRITE_GLOBAL_INT);
							invalidateGlobalSlot(sk, idx);
							if (needResult) {
								cb.iload(tmp);
								cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
								cb.astore(LAST_RESULT_SLOT);
							}
							return;
						}
						case AttributeLayout.SLOT_DOUBLE -> {
							final int tmp = allocLocal(JvmKind.DOUBLE);
							emitExprAs(cb, valExpr, JvmKind.DOUBLE);
							cb.dstore(tmp);
							cb.aload(SCOPE_SLOT);
							emitLoadConst(cb, modelSpecies, CD_ICLASS);
							cb.loadConstant(idx);
							cb.loadConstant(bit);
							cb.dload(tmp);
							emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
							cb.invokestatic(CD_RUNTIME, "writeGlobalDouble", MTD_WRITE_GLOBAL_DOUBLE);
							invalidateGlobalSlot(sk, idx);
							if (needResult) {
								cb.dload(tmp);
								cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
								cb.astore(LAST_RESULT_SLOT);
							}
							return;
						}
						case AttributeLayout.SLOT_BOOL -> {
							final int tmp = allocLocal(JvmKind.BOOL);
							emitExprAs(cb, valExpr, JvmKind.BOOL);
							cb.istore(tmp);
							cb.aload(SCOPE_SLOT);
							emitLoadConst(cb, modelSpecies, CD_ICLASS);
							cb.loadConstant(idx);
							cb.loadConstant(bit);
							cb.iload(tmp);
							emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
							cb.invokestatic(CD_RUNTIME, "writeGlobalBool", MTD_WRITE_GLOBAL_BOOL);
							invalidateGlobalSlot(sk, idx);
							if (needResult) {
								cb.iload(tmp);
								cb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
								cb.astore(LAST_RESULT_SLOT);
							}
							return;
						}
						default -> {}
					}
				}
			}

			if (!isLet && isDotVarAccess(varExpr)) {
				emitDotAssign(cb, varExpr, valExpr, needResult);
				return;
			}

			emitVarExprSetVal(cb, varExpr, valExpr, isLet, needResult);
		}

		private void emitDotAssign(final CodeBuilder cb, final IVarExpression<?> varExpr, final IExpression<?> valExpr,
				final boolean needResult) {
			final IExpression<?> ownerExpr = varExpr.getOwner();
			final IExpression<?> attrExpr = varExpr.getVar();
			final String attrName = attrExpr.literalValue();
			final int targetSlot = allocLocal(JvmKind.REF);
			emitExprAs(cb, ownerExpr, JvmKind.REF);
			cb.astore(targetSlot);

			final IClass targetSpecies = resolveSpeciesForType(ownerExpr.getGamlType(), ownerClass, modelSpecies);
			if (targetSpecies != null && valExpr != null) {
				targetSpecies.getAttributeLayout();
				final IVariable ivar = targetSpecies.getVar(attrName);
				if (ivar != null && ivar.isDirectSlotWritable()) {
					final byte sk = ivar.getSlotKind();
					final int idx = ivar.getSlotIndex();
					final int bit = ivar.getSlotBitIndex();
					if (sk != AttributeLayout.SLOT_NONE) {
						switch (sk) {
							case AttributeLayout.SLOT_INT -> {
								final int tmp = allocLocal(JvmKind.INT);
								emitExprAs(cb, valExpr, JvmKind.INT);
								cb.istore(tmp);
								cb.aload(SCOPE_SLOT);
								cb.aload(targetSlot);
								emitLoadConst(cb, targetSpecies, CD_ICLASS);
								cb.loadConstant(idx);
								cb.loadConstant(bit);
								cb.iload(tmp);
								cb.loadConstant(attrName);
								cb.invokestatic(CD_RUNTIME, "writeDotIntSlot", MTD_WRITE_DOT_INT);
								invalidateSlotCache();
								if (needResult) {
									cb.iload(tmp);
									cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_DOUBLE -> {
								final int tmp = allocLocal(JvmKind.DOUBLE);
								emitExprAs(cb, valExpr, JvmKind.DOUBLE);
								cb.dstore(tmp);
								cb.aload(SCOPE_SLOT);
								cb.aload(targetSlot);
								emitLoadConst(cb, targetSpecies, CD_ICLASS);
								cb.loadConstant(idx);
								cb.loadConstant(bit);
								cb.dload(tmp);
								cb.loadConstant(attrName);
								cb.invokestatic(CD_RUNTIME, "writeDotDoubleSlot", MTD_WRITE_DOT_DOUBLE);
								invalidateSlotCache();
								if (needResult) {
									cb.dload(tmp);
									cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_BOOL -> {
								final int tmp = allocLocal(JvmKind.BOOL);
								emitExprAs(cb, valExpr, JvmKind.BOOL);
								cb.istore(tmp);
								cb.aload(SCOPE_SLOT);
								cb.aload(targetSlot);
								emitLoadConst(cb, targetSpecies, CD_ICLASS);
								cb.loadConstant(idx);
								cb.loadConstant(bit);
								cb.iload(tmp);
								cb.loadConstant(attrName);
								cb.invokestatic(CD_RUNTIME, "writeDotBoolSlot", MTD_WRITE_DOT_BOOL);
								invalidateSlotCache();
								if (needResult) {
									cb.iload(tmp);
									cb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							case AttributeLayout.SLOT_OBJECT -> {
								final int tmp = allocLocal(JvmKind.REF);
								emitExprAs(cb, valExpr, JvmKind.REF);
								cb.astore(tmp);
								cb.aload(SCOPE_SLOT);
								cb.aload(targetSlot);
								emitLoadConst(cb, targetSpecies, CD_ICLASS);
								cb.loadConstant(idx);
								cb.loadConstant(bit);
								cb.aload(tmp);
								emitLoadConst(cb, ivar.getType(), CD_ITYPE);
								cb.loadConstant(attrName);
								cb.invokestatic(CD_RUNTIME, "writeDotObjSlot", MTD_WRITE_DOT_OBJ);
								invalidateSlotCache();
								if (needResult) {
									cb.aload(tmp);
									cb.astore(LAST_RESULT_SLOT);
								}
								return;
							}
							default -> {}
						}
					}
				}
			}

			final int tmpVal = allocLocal(JvmKind.REF);
			if (valExpr == null) {
				emitLoadConst(cb, varExpr.getGamlType(), CD_ITYPE);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ITYPE, "createDefaultValue", MTD_TYPE_DEFAULT);
			} else {
				emitExprAs(cb, valExpr, JvmKind.REF);
			}
			cb.astore(tmpVal);
			cb.aload(SCOPE_SLOT);
			cb.aload(targetSlot);
			cb.loadConstant(attrName);
			cb.aload(tmpVal);
			cb.invokestatic(CD_RUNTIME, "writeDotFallback", MTD_WRITE_DOT_FB);
			invalidateSlotCache();
			if (needResult) {
				cb.aload(tmpVal);
				cb.astore(LAST_RESULT_SLOT);
			}
		}

		private void emitDefaultForLocal(final CodeBuilder cb, final IType<?> type, final LocalSlot slot) {
			switch (slot.kind) {
				case INT, BOOL -> {
					cb.iconst_0();
					storeLocal(cb, slot);
				}
				case DOUBLE -> {
					cb.dconst_0();
					storeLocal(cb, slot);
				}
				case REF -> {
					if (type != null) {
						emitLoadConst(cb, type, CD_ITYPE);
						cb.aload(SCOPE_SLOT);
						cb.invokeinterface(CD_ITYPE, "createDefaultValue", MTD_TYPE_DEFAULT);
					} else {
						cb.aconst_null();
					}
					storeLocal(cb, slot);
				}
			}
		}

		private void emitVarExprSetVal(final CodeBuilder cb, final IVarExpression<?> varExpr, final IExpression<?> valExpr,
				final boolean isLet, final boolean needResult) {
			final int tmpVal = allocLocal(JvmKind.REF);
			if (valExpr == null) {
				emitLoadConst(cb, varExpr.getGamlType(), CD_ITYPE);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ITYPE, "createDefaultValue", MTD_TYPE_DEFAULT);
			} else {
				emitExprAs(cb, valExpr, JvmKind.REF);
			}
			cb.astore(tmpVal);
			emitLoadConst(cb, varExpr, CD_IVAR_EXPR);
			cb.aload(SCOPE_SLOT);
			cb.aload(tmpVal);
			if (isLet) { cb.iconst_1(); } else { cb.iconst_0(); }
			cb.invokeinterface(CD_IVAR_EXPR, "setVal", MTD_VAR_SETVAL);
			invalidateSlotCache();
			if (needResult) {
				cb.aload(tmpVal);
				cb.astore(LAST_RESULT_SLOT);
			}
		}

		private void emitIf(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!(stmt instanceof AbstractStatementSequence ifSeq)) {
				emitFallbackStatement(cb, stmt, "if-not-a-sequence");
				return;
			}
			// Only malformed let targets fall back to IfStatement; valid shadowing lets (`isolatedLocals`) now
			// compile natively by wrapping that branch in a dedicated scope push/pop frame (balanced across
			// normal exit, exceptions, return, break, continue, and early exit).
			if (containsMalformedLetDecl(ifSeq.getCommands())) {
				emitFallbackStatement(cb, stmt, "malformed-let");
				return;
			}
			final IStatement alt = BlockAnalyzer.findElseBranch(ifSeq);
			if (alt instanceof AbstractStatementSequence altSeq && containsMalformedLetDecl(altSeq.getCommands())) {
				emitFallbackStatement(cb, stmt, "malformed-let-in-else");
				return;
			}
			final boolean thenIsolated = containsIsolatedLetDecl(ifSeq.getCommands());
			final boolean elseIsolated =
					alt instanceof AbstractStatementSequence altSeq && containsIsolatedLetDecl(altSeq.getCommands());
			final IExpression<?> cond = stmt.getFacet(IKeyword.CONDITION);
			final Label elseLabel = cb.newLabel();
			final Label endLabel = cb.newLabel();

			if (cond != null) {
				emitExprAs(cb, cond, JvmKind.BOOL);
				cb.ifeq(elseLabel);
			}
			final Map<Long, LocalSlot> snap = snapshotSlotCache();
			if (thenIsolated) {
				emitFramedBranch(cb, ifSeq, needResult);
			} else if (inOutlinedMethod && inlineDepth == 0
					&& estimateStmtsBytes(ifSeq.getCommands()) > OUTLINE_TARGET_BYTES) {
				emitChunkCall(cb, ifSeq.getCommands(), needResult);
			} else {
				emitStatements(cb, ifSeq.getCommands(), needResult);
			}
			final Map<Long, LocalSlot> afterThen = snapshotSlotCache();
			if (alt != null) {
				cb.goto_(endLabel);
				cb.labelBinding(elseLabel);
				restoreSlotCache(snap);
				if (alt instanceof AbstractStatementSequence altSeq) {
					if (elseIsolated) {
						emitFramedBranch(cb, altSeq, needResult);
					} else if (inOutlinedMethod && inlineDepth == 0
							&& estimateStmtsBytes(altSeq.getCommands()) > OUTLINE_TARGET_BYTES) {
						emitChunkCall(cb, altSeq.getCommands(), needResult);
					} else {
						emitStatements(cb, altSeq.getCommands(), needResult);
					}
				} else {
					emitFallbackStatement(cb, alt, "else-not-a-sequence");
				}
				final Map<Long, LocalSlot> afterElse = snapshotSlotCache();
				cb.labelBinding(endLabel);
				mergeSlotCache(snap, afterThen, afterElse);
			} else {
				cb.labelBinding(elseLabel);
				mergeSlotCache(snap, afterThen, snap);
			}
		}

		/** Wraps an {@code if}/{@code else} branch containing shadowing {@code isolatedLocals} in a scope frame. */
		private void emitFramedBranch(final CodeBuilder cb, final AbstractStatementSequence branchSeq,
				final boolean needResult) {
			invalidateSlotCache();
			final int exSlot = allocLocal(JvmKind.REF);
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, branchSeq, CD_ISYM);
			cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_SYM);
			activeBranchFrames.push(branchSeq);
			try {
				cb.trying(tryCb -> {
					emitStatements(tryCb, branchSeq.getCommands(), needResult);
					tryCb.aload(SCOPE_SLOT);
					emitLoadConst(tryCb, branchSeq, CD_ISYM);
					tryCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					invalidateSlotCache();
					handlerCb.astore(exSlot);
					handlerCb.aload(SCOPE_SLOT);
					emitLoadConst(handlerCb, branchSeq, CD_ISYM);
					handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
			} finally {
				activeBranchFrames.pop();
				invalidateSlotCache();
			}
		}

		/** Pops the top {@code count} active branch frames in LIFO order before jumping out of framed branches. */
		private void emitPopBranchFrames(final CodeBuilder cb, final int count) {
			if (count <= 0) return;
			int remaining = count;
			for (final IStatement frame : activeBranchFrames) {
				if (remaining-- <= 0) { break; }
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, frame, CD_ISYM);
				cb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
			}
		}

		private boolean containsMalformedLetDecl(final IStatement[] commands) {
			if (commands == null) return false;
			for (final IStatement s : commands) {
				if (s == null) { continue; }
				if (IKeyword.LET.equals(s.getKeyword())) {
					final IExpression<?> n = s.getFacet(IKeyword.NAME);
					if (!(n instanceof IVarExpression<?> ve) || ve.getCategory() != IVarExpression.Category.TEMP)
						return true;
				}
			}
			return false;
		}

		private boolean containsEscapedLet(final IStatement[] commands) {
			if (commands == null) return false;
			for (final IStatement s : commands) {
				if (s == null) { continue; }
				if (IKeyword.LET.equals(s.getKeyword())) {
					final IExpression<?> n = s.getFacet(IKeyword.NAME);
					if (!(n instanceof IVarExpression<?> ve) || !jvmLocals.containsKey(ve.getName())) return true;
				}
			}
			return false;
		}

		/**
		 * True when {@code commands} directly declares a {@code let} that must force the enclosing {@code if} to
		 * fall back: a malformed target, or a name in {@link Analysis#isolatedLocals} whose inline rebinding
		 * would corrupt an outer binding of the same name (the interpreted IfStatement isolates such bindings in
		 * its own ExecutionContext frame). Kept separate from {@link #containsEscapedLet}, which still declines
		 * ANY non-local {@code let} for the constructs that cannot rebind inline (loop, try, switch).
		 */
		private boolean containsIsolatedLetDecl(final IStatement[] commands) {
			if (commands == null) return false;
			for (final IStatement s : commands) {
				if (s == null) { continue; }
				if (IKeyword.LET.equals(s.getKeyword())) {
					final IExpression<?> n = s.getFacet(IKeyword.NAME);
					if (!(n instanceof IVarExpression<?> ve) || ve.getCategory() != IVarExpression.Category.TEMP
							|| analysis.isolatedLocals().contains(ve.getName())) {
						return true;
					}
				}
			}
			return false;
		}

		private void emitLoop(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!(stmt instanceof AbstractStatementSequence loopSeq)) {
				emitFallbackStatement(cb, stmt, "loop-not-a-sequence");
				return;
			}
			final IExpression<?> times = stmt.getFacet(IKeyword.TIMES);
			final IExpression<?> whileCond = stmt.getFacet(IKeyword.WHILE);
			final IExpression<?> over = stmt.getFacet(IKeyword.OVER);
			final IExpression<?> from = stmt.getFacet(IKeyword.FROM);
			final IExpression<?> to = stmt.getFacet(IKeyword.TO);
			final IExpression<?> step = stmt.getFacet(IKeyword.STEP);
			final String varName = BlockAnalyzer.extractLoopVarName(stmt);

			// If this loop's body has escaped locals or fallback statements, we fall back to LoopStatement itself so
			// per-iteration frame reset (resetLoopContext) and try/finally semantics stay exact with zero complexity.
			final String decline = loopDeclineReason(loopSeq, varName);
			if (decline != null) {
				emitFallbackStatement(cb, stmt, decline);
				return;
			}

			final LocalSlot varSlot = varName != null ? jvmLocals.get(varName) : null;
			final IStatement[] body = loopSeq.getCommands();

			final int prevSimSlot = this.hoistedSimSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& (exprUsesGlobalSlot(whileCond, modelSpecies) || stmtsUseGlobalSlot(body, modelSpecies))) {
				this.hoistedSimSlot = emitHoistSimulation(cb, true);
			}
			// Promote local String accumulators (s <- s + ...) to a single StringBuilder across the loop to avoid
			// O(N^2) StringBuilder/String copies. Skip if the loop returns a value or its body may outline into a chunk.
			final List<String> promotedStrs = (!needResult && !(inOutlinedMethod && estimateStmtBytes(stmt) > OUTLINE_TARGET_BYTES))
					? findPromotableStringLocals(body, whileCond, times, over, from, to, step)
					: Collections.emptyList();
			final int[] promotedSbSlots = promotedStrs.isEmpty() ? null : new int[promotedStrs.size()];
			if (promotedSbSlots != null) {
				for (int i = 0; i < promotedStrs.size(); i++) {
					final String vName = promotedStrs.get(i);
					final LocalSlot vSlot = jvmLocals.get(vName);
					final int sbSlot = allocLocal(JvmKind.REF);
					cb.aload(SCOPE_SLOT);
					loadLocal(cb, vSlot);
					cb.loadConstant(64);
					cb.invokestatic(CD_RUNTIME, "newStringBuilder", MTD_NEW_SB);
					cb.astore(sbSlot);
					promotedSbSlots[i] = sbSlot;
					activeStringBuilders.put(vName, sbSlot);
				}
			}
			try {
				if (times != null) {
					emitLoopTimes(cb, times, varName, varSlot, body, needResult);
				} else if (whileCond != null) {
					emitLoopWhile(cb, whileCond, varName, varSlot, body, needResult);
				} else if (from != null && to != null) {
					final boolean isInt = from.getGamlType().id() == IType.INT && to.getGamlType().id() == IType.INT
							&& (step == null || step.getGamlType().id() == IType.INT);
					if (isInt) {
						emitLoopIntBounded(cb, from, to, step, varName, varSlot, body, needResult);
					} else {
						emitLoopFloatBounded(cb, from, to, step, varName, varSlot, body, needResult);
					}
				} else if (over != null) {
					emitLoopOver(cb, over, varName, varSlot, body, needResult);
				} else {
					emitFallbackStatement(cb, stmt, "no-loop-facet");
				}
			} finally {
				if (promotedSbSlots != null) {
					for (int i = 0; i < promotedStrs.size(); i++) {
						activeStringBuilders.remove(promotedStrs.get(i));
					}
				}
				this.hoistedSimSlot = prevSimSlot;
			}
			if (promotedSbSlots != null) {
				for (int i = 0; i < promotedStrs.size(); i++) {
					final LocalSlot vSlot = jvmLocals.get(promotedStrs.get(i));
					cb.aload(promotedSbSlots[i]);
					cb.invokevirtual(CD_STRING_BUILDER, "toString", MTD_SB_TO_STRING);
					storeLocal(cb, vSlot);
				}
			}
		}

		/**
		 * Returns the reason this loop must fall back to its interpreted form (a short tag kept for diagnostics
		 * at the decline call sites), or {@code null} when the loop body is fully compilable.
		 */
		private String loopDeclineReason(final AbstractStatementSequence loopSeq, final String varName) {
			if (varName != null && analysis.isolatedLocals().contains(varName)) return "escaped-loop-var";
			return firstFallbackReason(loopSeq.getCommands());
		}

		/**
		 * Returns the reason of the first statement in {@code commands} that forces its enclosing compiled
		 * construct (loop, switch, try) to fall back, or {@code null} when every statement is compilable.
		 * Compiled loop bodies bind their iterator only as a JVM local, so any statement that would read the
		 * scope (an escaped {@code let}, an unresolved action call, a non-whitelisted keyword, a container the
		 * compiled mutation path cannot handle, ...) rejects the whole construct.
		 */
		private String firstFallbackReason(final IStatement[] commands) {
			return firstFallbackReason(commands, false);
		}

		private String firstFallbackReason(final IStatement[] commands, final boolean inIsolatedBranch) {
			if (commands == null) return null;
			for (final IStatement s : commands) {
				if (s == null || s.getClass() == ArgStatement.class) { continue; }
				final String kw = s.getKeyword();
				if (kw == null) return "anonymous-statement";
				switch (kw) {
					case IKeyword.LET -> {
						final IExpression<?> n = s.getFacet(IKeyword.NAME);
						if (!(n instanceof IVarExpression<?> ve)) return "escaped-let";
						// Inside an if/else branch, emitIf pushes a branch frame around isolated lets; directly
						// inside a loop/switch/try body, an isolated let would corrupt an outer binding inline.
						if (!inIsolatedBranch && !jvmLocals.containsKey(ve.getName())
								&& analysis.isolatedLocals().contains(ve.getName()))
							return "escaped-let";
					}
					case IKeyword.SET, IKeyword.BREAK, IKeyword.CONTINUE, IKeyword.RETURN -> {}
					// A draw compiles as a native executeDraw dispatch: it cannot transfer control out of
					// the block, and BlockAnalyzer already escaped every temp its facets reference.
					case IKeyword.DRAW -> {}
					// A write compiles as a dispatch-only statement (emitWrite): same reasoning as draw.
					case IKeyword.WRITE -> {}
					// Both serial and parallel ask compile as dispatch-only statements (emitAsk / execCompiledAsk*).
					case IKeyword.ASK -> {
						if (!(s instanceof IStatement.Ask ask) || ask.getTarget() == null || ask.getSequence() == null)
							return "ask-invalid";
					}
					// A create compiles as a dispatch-only statement (emitCreate / execCompiledCreate): the
					// init block cannot transfer control out of the block.
					case IKeyword.CREATE -> {
						if (!(s instanceof IStatement.Create)) return "create-not-a-statement";
					}
					case IKeyword.ADD, IKeyword.PUT, IKeyword.REMOVE -> {
						if (!(s instanceof AbstractContainerStatement acs)) return "container-not-a-statement";
						// Binding-aware: a dotted target owned by a JVM local would be declined too, but
						// BlockAnalyzer already escaped such owners (or fell the enclosing block back), so this
						// safety net only fires if an owner slipped past the analysis.
						final String decline = LoweringRules.containerDeclineReason(acs, jvmLocals::containsKey);
						if (decline != null) return "container-" + decline;
					}
					case IKeyword.DO -> {
						final IExpression<?> fn = s.getFacet(IInternalFacets.INTERNAL_FUNCTION);
						if (!(fn instanceof IExpression.ActionCall ac)
								|| (resolveDirectActionCall(ac, ownerClass, modelSpecies) == null
										&& resolvePrimitiveActionCall(ac, ownerClass, modelSpecies) == null))
							return "unresolved-do";
					}
					case "die" -> {
						if (!isNativeDieCompilable(ownerClass)) return "keyword-die";
					}
					case IKeyword.IF -> {
						if (s instanceof AbstractStatementSequence seq) {
							if (containsMalformedLetDecl(seq.getCommands())) return "if-malformed-let";
							final String inner = firstFallbackReason(seq.getCommands(), true);
							if (inner != null) return "if-" + inner;
							final IStatement alt = BlockAnalyzer.findElseBranch(seq);
							if (alt instanceof AbstractStatementSequence altSeq) {
								if (containsMalformedLetDecl(altSeq.getCommands())) return "else-malformed-let";
								final String elseInner = firstFallbackReason(altSeq.getCommands(), true);
								if (elseInner != null) return "else-" + elseInner;
							} else if (alt != null) {
								return "else-not-a-sequence";
							}
						}
					}
					case IKeyword.LOOP -> {
						if (s instanceof AbstractStatementSequence seq) {
							final String innerVar = BlockAnalyzer.extractLoopVarName(s);
							if (innerVar != null && analysis.isolatedLocals().contains(innerVar))
								return "escaped-loop-var";
							final String inner = firstFallbackReason(seq.getCommands(), false);
							if (inner != null) return "loop-" + inner;
						}
					}
					case IKeyword.TRY -> {
						if (!(s instanceof AbstractStatementSequence seq)) return "try-not-a-sequence";
						if (BlockAnalyzer.containsDirectControlTransfer(seq.getCommands(), ownerClass, modelSpecies))
							return "control-transfer";
						final String inner = firstFallbackReason(seq.getCommands(), false);
						if (inner != null) return "try-" + inner;
						final IStatement c = BlockAnalyzer.findCatchBranch(seq);
						if (c instanceof AbstractStatementSequence cSeq) {
							final String catchInner = firstFallbackReason(cSeq.getCommands(), false);
							if (catchInner != null) return "catch-" + catchInner;
						} else if (c != null) {
							return "catch-not-a-sequence";
						}
					}
					case IKeyword.SWITCH -> {
						if (!(s instanceof IStatement.Switch sw) || sw.getSwitchValue() == null)
							return "switch-malformed";
						final IStatement[] ms = sw.getMatchStatements();
						if (ms != null) {
							for (final IStatement m : ms) {
								if (!(m instanceof AbstractStatementSequence mSeq) || !(m instanceof IStatement.Match))
									return "match-not-a-sequence";
								final String matchInner = firstFallbackReason(mSeq.getCommands(), false);
								if (matchInner != null) return "match-" + matchInner;
							}
						}
						final IStatement def = sw.getDefaultStatement();
						if (def instanceof AbstractStatementSequence defSeq) {
							final String defInner = firstFallbackReason(defSeq.getCommands(), false);
							if (defInner != null) return "default-" + defInner;
						} else if (def != null) {
							return "default-not-a-sequence";
						}
					}
					default -> {
						return "keyword-" + kw;
					}
				}
			}
			return null;
		}

		private boolean containsEscapedOrFallback(final IStatement[] commands) {
			return firstFallbackReason(commands) != null;
		}

		/**
		 * Stores the value on top of the operand stack (of {@code valueKind}) into the loop variable: either directly
		 * into its JVM local slot ({@code varSlot}) or into the current scope frame via {@code addVarWithValue} when
		 * the loop variable escaped (e.g., referenced by an {@code ask} body inside the loop).
		 */
		private void emitStoreLoopVar(final CodeBuilder cb, final String varName, final LocalSlot varSlot,
				final JvmKind valueKind) {
			if (varSlot != null) {
				convertKind(cb, valueKind, varSlot.kind);
				storeLocal(cb, varSlot);
			} else if (varName != null) {
				convertKind(cb, valueKind, JvmKind.REF);
				final int tmp = allocLocal(JvmKind.REF);
				cb.astore(tmp);
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(varName);
				cb.aload(tmp);
				cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
			} else if (valueKind == JvmKind.DOUBLE) {
				cb.pop2();
			} else {
				cb.pop();
			}
		}

		private void emitLoopTimes(final CodeBuilder cb, final IExpression<?> times, final String varName,
				final LocalSlot varSlot, final IStatement[] body, final boolean needResult) {
			final int maxSlot = allocLocal(JvmKind.INT);
			final int idxSlot = allocLocal(JvmKind.INT);
			emitExprAs(cb, times, JvmKind.INT);
			cb.istore(maxSlot);
			cb.iconst_0();
			cb.istore(idxSlot);

			final Label head = cb.newLabel();
			final Label cont = cb.newLabel();
			final Label exit = cb.newLabel();

			cb.labelBinding(head);
			invalidateSlotCache();
			cb.iload(idxSlot);
			cb.iload(maxSlot);
			cb.if_icmpge(exit);
			emitInterruptedBreak(cb, exit);
			if (varSlot != null && varSlot.kind == JvmKind.REF) {
				cb.aconst_null();
				storeLocal(cb, varSlot);
			} else if (varSlot == null && varName != null) {
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(varName);
				cb.aconst_null();
				cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
			}
			loopStack.push(new LoopContext(cont, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();
			cb.labelBinding(cont);
			cb.iinc(idxSlot, 1);
			cb.goto_(head);
			cb.labelBinding(exit);
			invalidateSlotCache();
		}

		private void emitLoopWhile(final CodeBuilder cb, final IExpression<?> cond, final String varName,
				final LocalSlot varSlot, final IStatement[] body, final boolean needResult) {
			final Label head = cb.newLabel();
			final Label exit = cb.newLabel();

			cb.labelBinding(head);
			invalidateSlotCache();
			emitInterruptedBreak(cb, exit);
			emitExprAs(cb, cond, JvmKind.BOOL);
			cb.ifeq(exit);
			if (varSlot != null && varSlot.kind == JvmKind.REF) {
				cb.aconst_null();
				storeLocal(cb, varSlot);
			} else if (varSlot == null && varName != null) {
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(varName);
				cb.aconst_null();
				cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
			}
			loopStack.push(new LoopContext(head, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();
			cb.goto_(head);
			cb.labelBinding(exit);
			invalidateSlotCache();
		}

		private void emitLoopIntBounded(final CodeBuilder cb, final IExpression<?> fromExpr, final IExpression<?> toExpr,
				final IExpression<?> stepExpr, final String varName, final LocalSlot varSlot, final IStatement[] body,
				final boolean needResult) {
			final int fromSlot = allocLocal(JvmKind.INT);
			final int toSlot = allocLocal(JvmKind.INT);
			emitExprAs(cb, fromExpr, JvmKind.INT);
			cb.istore(fromSlot);
			emitExprAs(cb, toExpr, JvmKind.INT);
			cb.istore(toSlot);

			// Fast counted 32-bit int loop when step is implicit (+1 or -1): emits body ONCE and breaks before
			// incrementing past `to`, avoiding both body duplication and 64-bit long counter conversions while still
			// preventing Integer.MAX_VALUE / MIN_VALUE wrap-around.
			if (stepExpr == null) {
				final int curSlot = allocLocal(JvmKind.INT);
				final int deltaSlot = allocLocal(JvmKind.INT);
				cb.iload(fromSlot);
				cb.istore(curSlot);
				final Label asc = cb.newLabel();
				final Label deltaDone = cb.newLabel();
				cb.iload(fromSlot);
				cb.iload(toSlot);
				cb.if_icmple(asc);
				cb.iconst_m1();
				cb.goto_(deltaDone);
				cb.labelBinding(asc);
				cb.iconst_1();
				cb.labelBinding(deltaDone);
				cb.istore(deltaSlot);

				final Label head = cb.newLabel();
				final Label cont = cb.newLabel();
				final Label exit = cb.newLabel();
				cb.labelBinding(head);
				invalidateSlotCache();
				emitInterruptedBreak(cb, exit);
				if (varSlot != null || varName != null) {
					cb.iload(curSlot);
					emitStoreLoopVar(cb, varName, varSlot, JvmKind.INT);
				}
				loopStack.push(new LoopContext(cont, exit, null, activeBranchFrames.size()));
				emitStatements(cb, body, needResult);
				loopStack.pop();

				cb.labelBinding(cont);
				cb.iload(curSlot);
				cb.iload(toSlot);
				cb.if_icmpeq(exit);
				cb.iload(curSlot);
				cb.iload(deltaSlot);
				cb.iadd();
				cb.istore(curSlot);
				cb.goto_(head);
				cb.labelBinding(exit);
				invalidateSlotCache();
				return;
			}

			final int stepSlot = allocLocal(JvmKind.INT);
			final int revSlot = allocLocal(JvmKind.BOOL);
			final int counterSlot = allocLong();

			// reverse = from > to
			final Label revFalse = cb.newLabel();
			final Label revDone = cb.newLabel();
			cb.iload(fromSlot);
			cb.iload(toSlot);
			cb.if_icmple(revFalse);
			cb.iconst_1();
			cb.goto_(revDone);
			cb.labelBinding(revFalse);
			cb.iconst_0();
			cb.labelBinding(revDone);
			cb.istore(revSlot);

			emitExprAs(cb, stepExpr, JvmKind.INT);
			cb.istore(stepSlot);
			invalidateSlotCache();

			final Label exit = cb.newLabel();
			final Label notEqual = cb.newLabel();
			final Label equalEnd = cb.newLabel();

			// If from == to: execute once regardless of step (exact LoopStatement semantics)
			cb.iload(fromSlot);
			cb.iload(toSlot);
			cb.if_icmpne(notEqual);
			emitInterruptedBreak(cb, exit);
			if (varSlot != null || varName != null) {
				cb.iload(fromSlot);
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.INT);
			}
			loopStack.push(new LoopContext(equalEnd, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();
			cb.labelBinding(equalEnd);
			cb.goto_(exit);

			// Direction check when from != to: if (reverse ? step > 0 : step < 0) skip loop
			cb.labelBinding(notEqual);
			invalidateSlotCache();
			final Label checkAsc = cb.newLabel();
			final Label dirOk = cb.newLabel();
			cb.iload(revSlot);
			cb.ifeq(checkAsc);
			cb.iload(stepSlot);
			cb.ifgt(exit);
			cb.goto_(dirOk);
			cb.labelBinding(checkAsc);
			cb.iload(stepSlot);
			cb.iflt(exit);

			// Widened long counter prevents int wrap-around at Integer.MAX_VALUE / MIN_VALUE
			cb.labelBinding(dirOk);
			cb.iload(fromSlot);
			cb.i2l();
			cb.lstore(counterSlot);

			final Label head = cb.newLabel();
			final Label cont = cb.newLabel();
			final Label condAsc = cb.newLabel();
			final Label bodyStart = cb.newLabel();

			cb.labelBinding(head);
			invalidateSlotCache();
			cb.iload(revSlot);
			cb.ifeq(condAsc);
			// reverse: counter >= to
			cb.lload(counterSlot);
			cb.iload(toSlot);
			cb.i2l();
			cb.lcmp();
			cb.iflt(exit);
			cb.goto_(bodyStart);
			cb.labelBinding(condAsc);
			// ascending: counter <= to
			cb.lload(counterSlot);
			cb.iload(toSlot);
			cb.i2l();
			cb.lcmp();
			cb.ifgt(exit);

			cb.labelBinding(bodyStart);
			emitInterruptedBreak(cb, exit);
			if (varSlot != null || varName != null) {
				cb.lload(counterSlot);
				cb.l2i();
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.INT);
			}
			loopStack.push(new LoopContext(cont, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();

			cb.labelBinding(cont);
			cb.lload(counterSlot);
			cb.iload(stepSlot);
			cb.i2l();
			cb.ladd();
			cb.lstore(counterSlot);
			cb.goto_(head);

			cb.labelBinding(exit);
			invalidateSlotCache();
		}

		private void emitLoopFloatBounded(final CodeBuilder cb, final IExpression<?> fromExpr, final IExpression<?> toExpr,
				final IExpression<?> stepExpr, final String varName, final LocalSlot varSlot, final IStatement[] body,
				final boolean needResult) {
			final int fromSlot = allocLocal(JvmKind.DOUBLE);
			final int toSlot = allocLocal(JvmKind.DOUBLE);
			final int stepSlot = allocLocal(JvmKind.DOUBLE);
			final int revSlot = allocLocal(JvmKind.BOOL);
			final int counterSlot = allocLocal(JvmKind.DOUBLE);

			emitExprAs(cb, fromExpr, JvmKind.DOUBLE);
			cb.dstore(fromSlot);
			emitExprAs(cb, toExpr, JvmKind.DOUBLE);
			cb.dstore(toSlot);

			// reverse = from > to
			final Label revFalse = cb.newLabel();
			final Label revDone = cb.newLabel();
			cb.dload(fromSlot);
			cb.dload(toSlot);
			cb.dcmpl();
			cb.ifle(revFalse);
			cb.iconst_1();
			cb.goto_(revDone);
			cb.labelBinding(revFalse);
			cb.iconst_0();
			cb.labelBinding(revDone);
			cb.istore(revSlot);

			if (stepExpr == null) {
				final Label asc = cb.newLabel();
				final Label stepDone = cb.newLabel();
				cb.iload(revSlot);
				cb.ifeq(asc);
				cb.loadConstant(-1.0d);
				cb.goto_(stepDone);
				cb.labelBinding(asc);
				cb.dconst_1();
				cb.labelBinding(stepDone);
				cb.dstore(stepSlot);
			} else {
				emitExprAs(cb, stepExpr, JvmKind.DOUBLE);
				cb.dstore(stepSlot);
			}
			invalidateSlotCache();

			final Label exit = cb.newLabel();
			final Label notEqual = cb.newLabel();
			final Label equalEnd = cb.newLabel();

			// from == to: execute once
			cb.dload(fromSlot);
			cb.dload(toSlot);
			cb.dcmpl();
			cb.ifne(notEqual);
			emitInterruptedBreak(cb, exit);
			if (varSlot != null || varName != null) {
				cb.dload(fromSlot);
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.DOUBLE);
			}
			loopStack.push(new LoopContext(equalEnd, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();
			cb.labelBinding(equalEnd);
			cb.goto_(exit);

			// Direction check
			cb.labelBinding(notEqual);
			invalidateSlotCache();
			final Label checkAsc = cb.newLabel();
			final Label dirOk = cb.newLabel();
			cb.iload(revSlot);
			cb.ifeq(checkAsc);
			cb.dload(stepSlot);
			cb.dconst_0();
			cb.dcmpl();
			cb.ifgt(exit);
			cb.goto_(dirOk);
			cb.labelBinding(checkAsc);
			cb.dload(stepSlot);
			cb.dconst_0();
			cb.dcmpg();
			cb.iflt(exit);

			cb.labelBinding(dirOk);
			cb.dload(fromSlot);
			cb.dstore(counterSlot);

			final Label head = cb.newLabel();
			final Label cont = cb.newLabel();
			final Label condAsc = cb.newLabel();
			final Label bodyStart = cb.newLabel();

			cb.labelBinding(head);
			invalidateSlotCache();
			cb.iload(revSlot);
			cb.ifeq(condAsc);
			// reverse: counter >= to
			cb.dload(counterSlot);
			cb.dload(toSlot);
			cb.dcmpl();
			cb.iflt(exit);
			cb.goto_(bodyStart);
			cb.labelBinding(condAsc);
			// ascending: counter <= to
			cb.dload(counterSlot);
			cb.dload(toSlot);
			cb.dcmpg();
			cb.ifgt(exit);

			cb.labelBinding(bodyStart);
			emitInterruptedBreak(cb, exit);
			if (varSlot != null || varName != null) {
				cb.dload(counterSlot);
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.DOUBLE);
			}
			loopStack.push(new LoopContext(cont, exit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();

			cb.labelBinding(cont);
			cb.dload(counterSlot);
			cb.dload(stepSlot);
			cb.dadd();
			cb.dstore(counterSlot);
			cb.goto_(head);

			cb.labelBinding(exit);
			invalidateSlotCache();
		}

		private void emitLoopOver(final CodeBuilder cb, final IExpression<?> overExpr, final String varName,
				final LocalSlot varSlot, final IStatement[] body, final boolean needResult) {
			final boolean primIntFast = varSlot != null && varSlot.kind == JvmKind.INT;
			final boolean primDoubleFast = varSlot != null && varSlot.kind == JvmKind.DOUBLE;
			final int objSlot = allocLocal(JvmKind.REF);
			final int arrSlot = allocLocal(JvmKind.REF);
			final int listSlot = allocLocal(JvmKind.REF);
			final int iterSlot = allocLocal(JvmKind.REF);
			final int primArrSlot = (primIntFast || primDoubleFast) ? allocLocal(JvmKind.REF) : -1;
			final int idxSlot = allocLocal(JvmKind.INT);
			final int lenSlot = allocLocal(JvmKind.INT);
			final int modeSlot = allocLocal(JvmKind.INT); // 0 = IShape[], 1 = RandomAccess List, 2 = Iterator, 3 = int[]/double[]

			final IExpression<?> mapKeysOwner = resolveMapKeysOwner(overExpr);
			if (mapKeysOwner != null && !stmtsMayMutateMap(body)) {
				// Read-only loop over m.keys: iterate keySet() directly without copying into a GamaList.
				cb.aload(SCOPE_SLOT);
				emitExprAs(cb, mapKeysOwner, JvmKind.REF);
				cb.invokestatic(CD_RUNTIME, "mapKeysIterable", MTD_MAP_KEYS_ITER);
			} else {
				emitExprAs(cb, overExpr, JvmKind.REF);
			}
			cb.astore(objSlot);

			final Label tryPop = cb.newLabel();
			final Label tryList = cb.newLabel();
			final Label tryIter = cb.newLabel();
			final Label loopHead = cb.newLabel();
			final Label loopCont = cb.newLabel();
			final Label loopExit = cb.newLabel();
			final Label bodyStart = cb.newLabel();

			// Initialize container locals so StackMapTable sees valid types across all paths
			cb.aconst_null();
			cb.astore(arrSlot);
			cb.aconst_null();
			cb.astore(listSlot);
			cb.aconst_null();
			cb.astore(iterSlot);
			if (primArrSlot >= 0) {
				cb.aconst_null();
				cb.astore(primArrSlot);
			}
			cb.iconst_0();
			cb.istore(idxSlot);
			cb.iconst_0();
			cb.istore(lenSlot);

			// Fast path 3: pure primitive GamaIntList / GamaFloatList -> raw int[] / double[] (zero boxing!)
			if (primIntFast || primDoubleFast) {
				cb.aload(objSlot);
				cb.invokestatic(CD_RUNTIME,
						primIntFast ? "extractPrimitiveIntArray" : "extractPrimitiveDoubleArray",
						primIntFast ? MTD_EXTRACT_PRIM_INT_ARR : MTD_EXTRACT_PRIM_DBL_ARR);
				cb.dup();
				cb.astore(primArrSlot);
				cb.ifnull(tryPop);
				cb.aload(objSlot);
				cb.checkcast(CD_LIST);
				cb.invokeinterface(CD_LIST, "size", MTD_LIST_SIZE);
				cb.istore(lenSlot);
				cb.iconst_3();
				cb.istore(modeSlot);
				cb.goto_(loopHead);
			}

			// Fast path 0: IPopulation / ISpecies -> IShape[]
			cb.labelBinding(tryPop);
			cb.aload(SCOPE_SLOT);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "extractOverArray", MTD_EXTRACT_OVER_ARRAY);
			cb.dup();
			cb.astore(arrSlot);
			cb.ifnull(tryList);
			cb.aload(arrSlot);
			cb.arraylength();
			cb.istore(lenSlot);
			cb.iconst_0();
			cb.istore(modeSlot);
			cb.goto_(loopHead);

			// Fast path 1: RandomAccess List
			cb.labelBinding(tryList);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "extractRandomAccessList", MTD_EXTRACT_RA_LIST);
			cb.dup();
			cb.astore(listSlot);
			cb.ifnull(tryIter);
			cb.aload(listSlot);
			cb.invokeinterface(CD_LIST, "size", MTD_LIST_SIZE);
			cb.istore(lenSlot);
			cb.iconst_1();
			cb.istore(modeSlot);
			cb.goto_(loopHead);

			// Fallback path 2: general Iterable
			cb.labelBinding(tryIter);
			cb.aload(SCOPE_SLOT);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "toIterable", MTD_TO_ITERABLE);
			cb.invokeinterface(CD_ITERABLE, "iterator", MTD_ITERATOR);
			cb.astore(iterSlot);
			cb.iconst_2();
			cb.istore(modeSlot);

			// Unified loop header (emits body ONCE so compiled bytecode stays compact!)
			final Label mode0 = cb.newLabel();
			final Label mode1 = cb.newLabel();
			final Label mode2 = cb.newLabel();

			cb.labelBinding(loopHead);
			invalidateSlotCache();
			if (primArrSlot >= 0) {
				cb.iload(modeSlot);
				cb.iconst_3();
				cb.if_icmpne(mode0);
				// mode 3: direct primitive int[] / double[]
				cb.iload(idxSlot);
				cb.iload(lenSlot);
				cb.if_icmpge(loopExit);
				emitInterruptedBreak(cb, loopExit);
				cb.aload(primArrSlot);
				cb.iload(idxSlot);
				if (primIntFast) {
					cb.iaload();
					storeLocal(cb, varSlot);
				} else {
					cb.daload();
					storeLocal(cb, varSlot);
				}
				cb.goto_(bodyStart);
			}

			cb.labelBinding(mode0);
			cb.iload(modeSlot);
			cb.ifne(mode1);
			// mode 0: array
			cb.iload(idxSlot);
			cb.iload(lenSlot);
			cb.if_icmpge(loopExit);
			emitInterruptedBreak(cb, loopExit);
			if (varSlot != null || varName != null) {
				cb.aload(arrSlot);
				cb.iload(idxSlot);
				cb.aaload();
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.REF);
			}
			cb.goto_(bodyStart);

			cb.labelBinding(mode1);
			cb.iload(modeSlot);
			cb.iconst_1();
			cb.if_icmpne(mode2);
			// mode 1: RandomAccess list
			cb.iload(idxSlot);
			cb.iload(lenSlot);
			cb.if_icmpge(loopExit);
			emitInterruptedBreak(cb, loopExit);
			if (varSlot != null || varName != null) {
				cb.aload(listSlot);
				cb.iload(idxSlot);
				cb.invokeinterface(CD_LIST, "get", MTD_LIST_GET);
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.REF);
			}
			cb.goto_(bodyStart);

			cb.labelBinding(mode2);
			// mode 2: Iterator
			cb.aload(iterSlot);
			cb.invokeinterface(CD_ITERATOR, "hasNext", MTD_HAS_NEXT);
			cb.ifeq(loopExit);
			emitInterruptedBreak(cb, loopExit);
			cb.aload(iterSlot);
			cb.invokeinterface(CD_ITERATOR, "next", MTD_NEXT);
			if (varSlot != null || varName != null) {
				emitStoreLoopVar(cb, varName, varSlot, JvmKind.REF);
			} else {
				cb.pop();
			}

			cb.labelBinding(bodyStart);
			loopStack.push(new LoopContext(loopCont, loopExit, null, activeBranchFrames.size()));
			emitStatements(cb, body, needResult);
			loopStack.pop();

			cb.labelBinding(loopCont);
			cb.iinc(idxSlot, 1);
			cb.goto_(loopHead);

			cb.labelBinding(loopExit);
			invalidateSlotCache();
		}

		private void emitInterruptedBreak(final CodeBuilder cb, final Label exit) {
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifne(exit);
		}

		private void emitEarlyExit(final CodeBuilder cb) {
			emitPopBranchFrames(cb, activeBranchFrames.size());
			invalidateSlotCache();
			if (inlineReturnLabel != null) {
				cb.aload(LAST_RESULT_SLOT);
				convertKind(cb, JvmKind.REF, inlineReturnSlot.kind);
				storeLocal(cb, inlineReturnSlot);
				cb.goto_(inlineReturnLabel);
				return;
			}
			if (inOutlinedMethod) {
				cb.aload(0);
				cb.aload(LAST_RESULT_SLOT);
				cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
				if (directAction != null) {
					cb.aload(0);
					cb.aload(LAST_RESULT_SLOT);
					convertKind(cb, JvmKind.REF, actionReturnKind);
					cb.putfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
				}
				cb.aload(0);
				cb.iconst_1();
				cb.putfield(outlineClassDesc, "_returned", CD_boolean);
				emitOutlinedChunkReturn(cb, 1);
				return;
			}
			if (directAction != null) {
				if (actionNeedsFrame) {
					cb.aload(LAST_RESULT_SLOT);
					convertKind(cb, JvmKind.REF, actionReturnKind);
					storeLocal(cb, new LocalSlot(actionRetSlot, actionReturnKind));
					cb.goto_(actionExitLabel);
				} else {
					cb.aload(LAST_RESULT_SLOT);
					convertKind(cb, JvmKind.REF, actionReturnKind);
					emitTypedReturn(cb, actionReturnKind);
				}
			} else {
				cb.aload(LAST_RESULT_SLOT);
				cb.areturn();
			}
		}

		private void emitTypedReturn(final CodeBuilder cb, final JvmKind kind) {
			switch (kind) {
				case INT, BOOL -> cb.ireturn();
				case DOUBLE -> cb.dreturn();
				case REF -> cb.areturn();
			}
		}

		private void emitBreak(final CodeBuilder cb) {
			final LoopContext loop = loopStack.peek();
			if (loop != null) {
				emitPopBranchFrames(cb, activeBranchFrames.size() - loop.branchFrameDepth);
				invalidateSlotCache();
				cb.goto_(loop.breakLabel);
			} else if (inOutlinedMethod && chunkCanBreak) {
				emitPopBranchFrames(cb, activeBranchFrames.size());
				invalidateSlotCache();
				cb.aload(0);
				cb.aload(LAST_RESULT_SLOT);
				cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
				cb.iconst_2();
				cb.ireturn();
			} else {
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "setBreakStatus", MTD_SCOPE_VOID);
				emitEarlyExit(cb);
			}
		}

		private void emitContinue(final CodeBuilder cb) {
			for (final LoopContext loop : loopStack) {
				if (loop.continueLabel != null) {
					emitPopBranchFrames(cb, activeBranchFrames.size() - loop.branchFrameDepth);
					invalidateSlotCache();
					cb.goto_(loop.continueLabel);
					return;
				}
			}
			if (inOutlinedMethod && chunkCanContinue) {
				emitPopBranchFrames(cb, activeBranchFrames.size());
				invalidateSlotCache();
				cb.aload(0);
				cb.aload(LAST_RESULT_SLOT);
				cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
				cb.iconst_3();
				cb.ireturn();
				return;
			}
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "setContinueStatus", MTD_SCOPE_VOID);
			emitEarlyExit(cb);
		}

		private void emitReturn(final CodeBuilder cb, final IStatement stmt) {
			final IExpression<?> val = stmt.getFacet(IKeyword.VALUE);
			if (inlineReturnLabel != null) {
				if (val == null) {
					cb.aconst_null();
					convertKind(cb, JvmKind.REF, inlineReturnSlot.kind);
				} else {
					emitExprAs(cb, val, inlineReturnSlot.kind);
				}
				storeLocal(cb, inlineReturnSlot);
				emitPopBranchFrames(cb, activeBranchFrames.size());
				invalidateSlotCache();
				cb.goto_(inlineReturnLabel);
				return;
			}
			if (inOutlinedMethod) {
				if (directAction != null) {
					final LocalSlot tmp = new LocalSlot(allocLocal(actionReturnKind), actionReturnKind);
					if (val == null) {
						cb.aconst_null();
						convertKind(cb, JvmKind.REF, actionReturnKind);
					} else {
						emitExprAs(cb, val, actionReturnKind);
					}
					storeLocal(cb, tmp);
					cb.aload(0);
					loadLocal(cb, tmp);
					cb.putfield(outlineClassDesc, "_retVal", classDescFor(actionReturnKind));
				} else {
					if (val == null) {
						cb.aconst_null();
					} else {
						emitExprAs(cb, val, JvmKind.REF);
					}
					cb.astore(LAST_RESULT_SLOT);
					cb.aload(0);
					cb.aload(LAST_RESULT_SLOT);
					cb.putfield(outlineClassDesc, "_lastResult", CD_Object);
					cb.aload(SCOPE_SLOT);
					cb.invokeinterface(CD_ISCOPE, "setReturnStatus", MTD_SCOPE_VOID);
				}
				cb.aload(0);
				cb.iconst_1();
				cb.putfield(outlineClassDesc, "_returned", CD_boolean);
				emitPopBranchFrames(cb, activeBranchFrames.size());
				invalidateSlotCache();
				emitOutlinedChunkReturn(cb, 1);
				return;
			}
			if (directAction != null) {
				if (actionNeedsFrame) {
					if (val == null) {
						cb.aconst_null();
						convertKind(cb, JvmKind.REF, actionReturnKind);
					} else {
						emitExprAs(cb, val, actionReturnKind);
					}
					storeLocal(cb, new LocalSlot(actionRetSlot, actionReturnKind));
					emitPopBranchFrames(cb, activeBranchFrames.size());
					invalidateSlotCache();
					cb.goto_(actionExitLabel);
				} else {
					if (val == null) {
						cb.aconst_null();
						convertKind(cb, JvmKind.REF, actionReturnKind);
					} else {
						emitExprAs(cb, val, actionReturnKind);
					}
					if (!activeBranchFrames.isEmpty()) {
						final LocalSlot tmp = new LocalSlot(allocLocal(actionReturnKind), actionReturnKind);
						storeLocal(cb, tmp);
						emitPopBranchFrames(cb, activeBranchFrames.size());
						loadLocal(cb, tmp);
					}
					invalidateSlotCache();
					emitTypedReturn(cb, actionReturnKind);
				}
				return;
			}
			if (val == null) {
				cb.aconst_null();
			} else {
				emitExprAs(cb, val, JvmKind.REF);
			}
			cb.astore(LAST_RESULT_SLOT);
			emitPopBranchFrames(cb, activeBranchFrames.size());
			invalidateSlotCache();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "setReturnStatus", MTD_SCOPE_VOID);
			cb.aload(LAST_RESULT_SLOT);
			cb.areturn();
		}

		private void emitDo(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			final IExpression<?> fn = stmt.getFacet(IInternalFacets.INTERNAL_FUNCTION);
			if (fn instanceof IExpression.ActionCall ac) {
				JvmKind kind = tryEmitDirectActionCall(cb, ac);
				if (kind == null) { kind = tryEmitPrimitiveActionCall(cb, ac); }
				if (kind != null) {
					if (needResult) {
						convertKind(cb, kind, JvmKind.REF);
						cb.astore(LAST_RESULT_SLOT);
					} else {
						if (kind == JvmKind.DOUBLE) { cb.pop2(); } else { cb.pop(); }
					}
					final Label noFlow = cb.newLabel();
					cb.aload(SCOPE_SLOT);
					cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
					cb.ifeq(noFlow);
					emitEarlyExit(cb);
					cb.labelBinding(noFlow);
					return;
				}
			}
			emitFallbackStatement(cb, stmt, "do-not-resolved");
		}

		/**
		 * Native compilation of the bare {@code die} statement: the self-targeted form of {@code do die},
		 * routed through the exact same {@link BytecodeRuntime#invokePrimitiveSelf} helper (including its
		 * monomorphic-self decline path, which falls back to interpreted action dispatch at runtime).
		 * {@code primDie} sets the scope death status, so {@code scope.interrupted()} becomes true and the
		 * early-exit tail below terminates compiled loop/ask/method exactly as the interpreted path does.
		 */
		private void emitDieStatement(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			final IClass selfSpecies = ownerClass;
			if (!isNativeDieCompilable(selfSpecies)) {
				emitFallbackStatement(cb, stmt, "die-not-native");
				return;
			}
			final PrimitiveStatement prim = (PrimitiveStatement) selfSpecies.getAction("die");
			cb.aload(SCOPE_SLOT);
			cb.aload(SELF_SLOT);
			emitLoadConst(cb, selfSpecies, CD_ICLASS);
			emitLoadConst(cb, prim, CD_PRIM_STMT);
			cb.loadConstant("die");
			cb.aconst_null();
			cb.aconst_null();
			cb.invokestatic(CD_RUNTIME, "invokePrimitiveSelf", MTD_INVOKE_PRIM_SELF);
			invalidateSlotCache();
			if (needResult) {
				cb.astore(LAST_RESULT_SLOT);
			} else {
				cb.pop();
			}
			final Label noFlow = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(noFlow);
			emitEarlyExit(cb);
			cb.labelBinding(noFlow);
		}

		/**
		 * Native dispatch of a draw statement: the call itself is emitted inline instead of routing through
		 * the generic fallback dispatch, but the statement still executes via {@link IScope#executeDraw} so its
		 * facet expressions keep evaluating at runtime against the scope (BlockAnalyzer escapes its subtree
		 * accordingly). This is the same runtime entry the interpreter's drawsOnly aspect loop uses.
		 * A false result mirrors the fallback path: executeDraw's canContinue guard (the fallback would have
		 * returned EXECUTION_FAILED) stops the sequence. The interrupted check afterwards mirrors
		 * emitFallbackStatement: facets may run code that triggers die/return mid-draw. The interpreted return
		 * value of a draw (a drawing envelope, or null in headless mode) is not observable through
		 * executeDraw, so the last-result slot gets null; this matches the long-standing drawsOnly aspect path
		 * and no GAML code consumes a drawing envelope.
		 */
		private void emitDraw(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			// Temps of the enclosing compiled block read by this draw would otherwise have to escape to the
			// ExecutionContext (falling the whole loop back); instead their current values are seeded into a
			// dedicated frame the interpreted dispatch reads through. The draw still evaluates every facet
			// at runtime, so its reads keep execution-time semantics on the current values.
			final String[] reads = dispatchLocalReadsFor(stmt);
			invalidateSlotCache();
			emitDispatchFrameOpen(cb, stmt, reads);
			final int index = classData.size();
			classData.add(stmt);
			if (reads.length > 0) {
				// The frame must be popped even when the interpreted dispatch throws, so the cleanup mirrors the
				// compiled-action push/pop idiom instead of relying on a straight-line pop.
				final Label exitLabel = cb.newLabel();
				final int drawnSlot = allocLocal(JvmKind.BOOL);
				final int exSlot = allocLocal(JvmKind.REF);
				cb.trying(tryCb -> {
					tryCb.aload(SCOPE_SLOT);
					tryCb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ISTMT_DRAW, index));
					tryCb.invokeinterface(CD_ISCOPE, "executeDraw", MTD_EXEC_DRAW);
					tryCb.istore(drawnSlot);
					emitDispatchFrameClose(tryCb, stmt);
					tryCb.goto_(exitLabel);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					emitDispatchFrameClose(handlerCb, stmt);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
				cb.labelBinding(exitLabel);
				// drawnSlot is a boolean stored with istore: load it with iload, not aload (slot-kind mismatch
				// would fail verification with "integer not assignable to reference type").
				cb.iload(drawnSlot);
			} else {
				cb.aload(SCOPE_SLOT);
				cb.ldc(DynamicConstantDesc.ofNamed(BSM_CLASS_DATA_AT, "_", CD_ISTMT_DRAW, index));
				cb.invokeinterface(CD_ISCOPE, "executeDraw", MTD_EXEC_DRAW);
			}
			final Label notInterrupted = cb.newLabel();
			cb.ifne(notInterrupted);
			emitEarlyExit(cb);
			cb.labelBinding(notInterrupted);
			if (needResult) {
				cb.aconst_null();
				cb.astore(LAST_RESULT_SLOT);
			}
			final Label noFlow = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(noFlow);
			emitEarlyExit(cb);
			cb.labelBinding(noFlow);
		}

		/**
		 * Dispatch-only compilation of {@code write}: the statement itself still runs interpreted through the
		 * same runtime dispatch the fallback path uses ({@code IScope.executeInCurrentContext}), so its VALUE
		 * facet expressions evaluate against the scope at runtime and the observable write is unchanged. What
		 * compiling the dispatch buys is that a write (typically in a {@code switch} default branch) no longer
		 * forces its enclosing switch or loop to fall back. BlockAnalyzer escapes every temp the write
		 * references exactly as a fallback statement would, keeping those values visible where the interpreted
		 * dispatch reads them. A write cannot transfer control, but the failure and interruption tails mirror
		 * the fallback emission so a subclass registered under the same keyword keeps fallback semantics.
		 */
		private void emitWrite(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			// Same frame materialization as emitDraw for temps read by the interpreted dispatch.
			final String[] reads = dispatchLocalReadsFor(stmt);
			invalidateSlotCache();
			emitDispatchFrameOpen(cb, stmt, reads);
			final int resSlot = allocLocal(JvmKind.REF);
			if (reads.length > 0) {
				// Frame cleanup must run on the throwing path too, mirroring the compiled-action idiom.
				final Label exitLabel = cb.newLabel();
				final int exSlot = allocLocal(JvmKind.REF);
				cb.trying(tryCb -> {
					tryCb.aload(SCOPE_SLOT);
					emitLoadConst(tryCb, stmt, CD_ISTMT);
					tryCb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
					tryCb.astore(resSlot);
					emitDispatchFrameClose(tryCb, stmt);
					tryCb.goto_(exitLabel);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					emitDispatchFrameClose(handlerCb, stmt);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
				cb.labelBinding(exitLabel);
			} else {
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, stmt, CD_ISTMT);
				cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
				cb.astore(resSlot);
			}
			final Label okLabel = cb.newLabel();
			cb.aload(resSlot);
			cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
			cb.ifeq(okLabel);
			emitEarlyExit(cb);
			cb.labelBinding(okLabel);
			cb.aload(resSlot);
			cb.astore(LAST_RESULT_SLOT);
			final Label noFlow = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(noFlow);
			emitEarlyExit(cb);
			cb.labelBinding(noFlow);
		}

		/**
		 * Returns the JVM-local temps this dispatch-only statement (draw, write) reads and that are still compiled
		 * as JVM locals at emission time; escaped names resolve through the scope at runtime and are skipped. */
		private String[] dispatchLocalReadsFor(final IStatement stmt) {
			final Set<String> reads = analysis.dispatchLocalReads().get(stmt);
			if (reads == null || reads.isEmpty()) return new String[0];
			return reads.stream().filter(jvmLocals::containsKey).toArray(String[]::new);
		}

		/** Pushes a fresh ExecutionContext frame and seeds it with the given temps' current values. */
		private void emitDispatchFrameOpen(final CodeBuilder cb, final IStatement stmt, final String[] reads) {
			if (reads.length == 0) return;
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, stmt, CD_ISYM);
			cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_SYM);
			for (final String name : reads) {
				final LocalSlot slot = jvmLocals.get(name);
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(name);
				loadLocal(cb, slot);
				convertKind(cb, slot.kind, JvmKind.REF);
				cb.invokeinterface(CD_ISCOPE, "addVarWithValue", MTD_SCOPE_ADD_VAR);
			}
		}

		/** Pops the dispatch frame seeded by {@link #emitDispatchFrameOpen}. */
		private void emitDispatchFrameClose(final CodeBuilder cb, final IStatement stmt) {
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, stmt, CD_ISYM);
			cb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_SYM);
		}

		/**
		 * Native compilation of the bare {@code create} statement. Creation itself stays in the runtime
		 * ({@code BytecodeRuntime.execCompiledCreate} delegates to the statement's own {@code executeOn}), so the
		 * compiled path only skips the generic interpreted statement dispatch. Species constants are not baked
		 * into generated code: the runtime {@code CreateStatement.findPopulation} already resolves the species
		 * directly, and the temporary species-lookup counter quantifies whether baking it would pay off.
		 */
		private void emitCreate(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!isNativeCreateCompilable(stmt)) {
				emitFallbackStatement(cb, stmt, "create-not-native");
				return;
			}
			boolean loweredDirect = false;
			if (stmt.getClass() == CreateStatement.class) {
				final CreateStatement cs = (CreateStatement) stmt;
				final IExpression<?> spExpr = cs.getSpeciesExpr();
				final ITypeDescription denoted = spExpr == null ? null : spExpr.getGamlType().getDenotedSpecies();
				if (denoted instanceof ISpeciesDescription sd && !(denoted instanceof IModelDescription)
						&& !sd.isAbstract() && !sd.isMirror() && !sd.isGrid()) {
					final String speciesName = sd.getName();
					final Arguments initArgs = cs.getInitArgs();
					final IExpression<?> numExpr = cs.getNumberExpr();
					final int countSlot = allocLocal(JvmKind.INT);
					if (numExpr == null) {
						cb.iconst_1();
					} else {
						emitExprAs(cb, numExpr, JvmKind.INT);
					}
					cb.istore(countSlot);
					cb.aload(SCOPE_SLOT);
					cb.loadConstant(speciesName);
					cb.iload(countSlot);
					if (initArgs == null || initArgs.isEmpty()) {
						emitLoadConst(cb, cs.getSequence(), CD_ISTMT_REMOTE);
						if (cs.getReturnsVar() != null) {
							emitLoadConst(cb, cs.getReturnsVar(), CD_IVAR_EXPR);
						} else {
							cb.aconst_null();
						}
						emitLoadConst(cb, stmt, CD_ISTMT);
						cb.invokestatic(CD_RUNTIME, "execCreateBare", MTD_EXEC_CREATE_BARE);
					} else {
						final String[] argNames = new String[initArgs.size()];
						final IExpression<?>[] argExprs = new IExpression<?>[initArgs.size()];
						int idx = 0;
						for (final var e : initArgs.entrySet()) {
							argNames[idx] = e.getKey();
							final IExpression<?> expr = e.getValue().getExpression();
							LoweringRules.precompile(expr, ownerClass, modelSpecies);
							argExprs[idx] = expr;
							idx++;
						}
						emitLoadConst(cb, argNames, CD_STRING_ARRAY);
						emitLoadConst(cb, argExprs, CD_IEXPR_ARRAY);
						emitLoadConst(cb, cs.getSequence(), CD_ISTMT_REMOTE);
						if (cs.getReturnsVar() != null) {
							emitLoadConst(cb, cs.getReturnsVar(), CD_IVAR_EXPR);
						} else {
							cb.aconst_null();
						}
						emitLoadConst(cb, stmt, CD_ISTMT);
						cb.invokestatic(CD_RUNTIME, "execCreateWithInit", MTD_EXEC_CREATE_INIT);
					}
					loweredDirect = true;
				}
			}
			if (!loweredDirect) {
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, stmt, CD_ISTMT);
				cb.invokestatic(CD_RUNTIME, "execCompiledCreate", MTD_EXEC_CREATE);
			}
			invalidateSlotCache();
			final int resSlot = allocLocal(JvmKind.REF);
			cb.astore(resSlot);
			final Label okLabel = cb.newLabel();
			cb.aload(resSlot);
			cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
			cb.ifeq(okLabel);
			emitEarlyExit(cb);
			cb.labelBinding(okLabel);
			if (needResult) {
				cb.aload(resSlot);
				cb.astore(LAST_RESULT_SLOT);
			}
			// A compiled create may have run its per-agent init block, which can contain die or return; stop as
			// soon as the scope is interrupted, like the interpreted dispatch does.
			final Label noFlow = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(noFlow);
			emitEarlyExit(cb);
			cb.labelBinding(noFlow);
		}

		/**
		 * True for the static forms of {@code create} compiled natively. Declined (interpreted fallback):
		 * source-driven creation ({@code from:} CSV/GIS/geometry/data) which the create delegates handle, and
		 * creation whose statically denoted type is a simulation/experiment model or an abstract, mirror or grid
		 * species. A species expression resolved only at runtime is accepted: the compiled path resolves it
		 * through the statement's own runtime path, exactly like the interpreted dispatch does.
		 */
		private static boolean isNativeCreateCompilable(final IStatement stmt) {
			if (!(stmt instanceof IStatement.Create)) return false;
			if (stmt.getFacet(IKeyword.FROM) != null) return false;
			final IExpression<?> speciesExpr = stmt.getFacet(IKeyword.SPECIES);
			if (speciesExpr == null) return true; // species inferred from the type context, resolved at runtime
			final ITypeDescription denoted = speciesExpr.getGamlType().getDenotedSpecies();
			if (denoted == null) return true; // dynamic species expression: resolved at runtime
			if (denoted instanceof IModelDescription) return false; // create sim/exp: experiment machinery
			// Defensive: the GAML validator already rejects abstract/mirror/grid creation targets.
			return denoted instanceof ISpeciesDescription sd && !sd.isAbstract() && !sd.isMirror() && !sd.isGrid();
		}

		private void emitAsk(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (stmt instanceof IStatement.Ask ask && ask.getTarget() != null && ask.getSequence() != null) {
				final int targetSlot = allocLocal(JvmKind.REF);
				emitExprAs(cb, ask.getTarget(), JvmKind.REF);
				cb.astore(targetSlot);
				if (ask.getParallel() == null) {
					cb.aload(SCOPE_SLOT);
					cb.aload(targetSlot);
					emitLoadConst(cb, ask.getSequence(), CD_ISTMT_REMOTE);
					emitLoadConst(cb, stmt, CD_ISTMT);
					cb.invokestatic(CD_RUNTIME, "execCompiledAsk", MTD_EXEC_ASK);
				} else {
					final int parSlot = allocLocal(JvmKind.REF);
					emitExprAs(cb, ask.getParallel(), JvmKind.REF);
					cb.astore(parSlot);
					cb.aload(SCOPE_SLOT);
					cb.aload(targetSlot);
					cb.aload(parSlot);
					emitLoadConst(cb, ask.getParallel(), CD_IEXPR);
					emitLoadConst(cb, ask.getSequence(), CD_ISTMT_REMOTE);
					emitLoadConst(cb, stmt, CD_ISTMT);
					cb.invokestatic(CD_RUNTIME, "execCompiledAskParallel", MTD_EXEC_ASK_PAR);
				}
				invalidateSlotCache();
				if (needResult) {
					cb.astore(LAST_RESULT_SLOT);
				} else {
					cb.pop();
				}
				final Label noFlow = cb.newLabel();
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
				cb.ifeq(noFlow);
				emitEarlyExit(cb);
				cb.labelBinding(noFlow);
				return;
			}
			emitFallbackStatement(cb, stmt, "ask-invalid");
		}

		private void emitContainerMutation(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!(stmt instanceof AbstractContainerStatement acs)) {
				emitFallbackStatement(cb, stmt, "container-not-a-statement");
				return;
			}
			final String decline = LoweringRules.containerDeclineReason(acs, jvmLocals::containsKey);
			if (decline != null) {
				emitFallbackStatement(cb, stmt, decline);
				return;
			}
			// Primitive GamaFloatList / GamaIntList unboxed fast paths for plain `list << v` and `list[i] <- v`.
			final IExpression<?> listExpr = acs.getContainerExpr();
			final IExpression<?> idxExpr = acs.getIndexExpr();
			final IExpression<?> itemExpr = acs.getItemExpr();
			final boolean listIsPrimTarget = acs.isDirectContainer() && !acs.isAllFacet() && listExpr != null
					&& listExpr.getGamlType() != null && listExpr.getGamlType().id() == IType.LIST
					&& listExpr.getGamlType().getContentType() != null && itemExpr != null
					&& !containerVarNeedsWriteback(listExpr);
			if (listIsPrimTarget) {
				final int ctId = listExpr.getGamlType().getContentType().id();
				final int itemTid = itemExpr.getGamlType() != null ? itemExpr.getGamlType().id() : IType.NONE;
				if (stmt.getClass() == AddStatement.class && idxExpr == null
						&& ((ctId == IType.FLOAT && (itemTid == IType.FLOAT || itemTid == IType.INT))
								|| (ctId == IType.INT && itemTid == IType.INT))) {
					final int contSlot = allocLocal(JvmKind.REF);
					emitExprAs(cb, listExpr, JvmKind.REF);
					cb.astore(contSlot);
					cb.aload(SCOPE_SLOT);
					cb.aload(contSlot);
					if (ctId == IType.FLOAT) {
						emitExprAs(cb, itemExpr, JvmKind.DOUBLE);
						emitLoadConst(cb, acs, CD_CONTAINER_STMT);
						cb.invokestatic(CD_RUNTIME, "listAppendDouble", MTD_LIST_APPEND_DOUBLE);
					} else {
						emitExprAs(cb, itemExpr, JvmKind.INT);
						emitLoadConst(cb, acs, CD_CONTAINER_STMT);
						cb.invokestatic(CD_RUNTIME, "listAppendInt", MTD_LIST_APPEND_INT);
					}
					invalidateSlotCache();
					if (needResult) { cb.astore(LAST_RESULT_SLOT); } else { cb.pop(); }
					return;
				}
				if (stmt.getClass() == PutStatement.class && idxExpr != null && idxExpr.getGamlType() != null
						&& idxExpr.getGamlType().id() == IType.INT
						&& ((ctId == IType.FLOAT && (itemTid == IType.FLOAT || itemTid == IType.INT))
								|| (ctId == IType.INT && itemTid == IType.INT))) {
					final int contSlot = allocLocal(JvmKind.REF);
					final int iSlot = allocLocal(JvmKind.INT);
					emitExprAs(cb, listExpr, JvmKind.REF);
					cb.astore(contSlot);
					emitExprAs(cb, idxExpr, JvmKind.INT);
					cb.istore(iSlot);
					cb.aload(SCOPE_SLOT);
					cb.aload(contSlot);
					cb.iload(iSlot);
					if (ctId == IType.FLOAT) {
						emitExprAs(cb, itemExpr, JvmKind.DOUBLE);
						emitLoadConst(cb, acs, CD_CONTAINER_STMT);
						cb.invokestatic(CD_RUNTIME, "listPutDouble", MTD_LIST_PUT_DOUBLE);
					} else {
						emitExprAs(cb, itemExpr, JvmKind.INT);
						emitLoadConst(cb, acs, CD_CONTAINER_STMT);
						cb.invokestatic(CD_RUNTIME, "listPutInt", MTD_LIST_PUT_INT);
					}
					invalidateSlotCache();
					if (needResult) { cb.astore(LAST_RESULT_SLOT); } else { cb.pop(); }
					return;
				}
			}
			final int contSlot = allocLocal(JvmKind.REF);
			final int posSlot = allocLocal(JvmKind.REF);
			final int itemSlot = allocLocal(JvmKind.REF);
			emitExprAs(cb, listExpr, JvmKind.REF);
			cb.astore(contSlot);
			if (idxExpr != null) {
				emitExprAs(cb, idxExpr, JvmKind.REF);
			} else {
				cb.aconst_null();
			}
			cb.astore(posSlot);
			if (itemExpr != null) {
				emitExprAs(cb, itemExpr, JvmKind.REF);
			} else {
				cb.aconst_null();
			}
			cb.astore(itemSlot);

			emitLoadConst(cb, acs, CD_CONTAINER_STMT);
			cb.aload(SCOPE_SLOT);
			cb.aload(contSlot);
			cb.aload(posSlot);
			cb.aload(itemSlot);
			cb.invokevirtual(CD_CONTAINER_STMT, "applyEvaluated", MTD_APPLY_EVALUATED);
			invalidateSlotCache();
			if (needResult) {
				cb.astore(LAST_RESULT_SLOT);
			} else {
				cb.pop();
			}
		}

		/** True when an agent-attribute container may have a setter/listener requiring Issue #1048 writeback. */
		private boolean containerVarNeedsWriteback(final IExpression<?> listExpr) {
			if (!(listExpr instanceof IVarExpression.Agent<?> ave)) return false;
			if (isDotVarAccess(ave)) return true;
			final IVariable v = ownerClass == null ? null : ownerClass.getVar(ave.getName());
			return v == null || !v.isDirectSlotWritable() || v.hasChangeListeners();
		}

		private void emitTry(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!(stmt instanceof AbstractStatementSequence trySeq)) {
				emitFallbackStatement(cb, stmt, "try-not-a-sequence");
				return;
			}
			if (containsEscapedLet(trySeq.getCommands())
					|| BlockAnalyzer.containsDirectControlTransfer(trySeq.getCommands(), ownerClass, modelSpecies)) {
				emitFallbackStatement(cb, stmt, "escaped-let-or-control-transfer");
				return;
			}
			final IStatement catchStmt = BlockAnalyzer.findCatchBranch(trySeq);
			final IStatement[] catchBody;
			if (catchStmt instanceof AbstractStatementSequence catchSeq) {
				if (containsEscapedLet(catchSeq.getCommands())) {
					emitFallbackStatement(cb, stmt, "catch-escaped-let");
					return;
				}
				catchBody = catchSeq.getCommands();
			} else if (catchStmt != null) {
				emitFallbackStatement(cb, stmt, "catch-not-a-sequence");
				return;
			} else {
				catchBody = null;
			}

			final int exSlot = allocLocal(JvmKind.REF);
			invalidateSlotCache();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "enableTryMode", MTD_SCOPE_VOID);
			cb.trying(tryCb -> {
				emitStatements(tryCb, trySeq.getCommands(), needResult);
				tryCb.aload(SCOPE_SLOT);
				tryCb.invokeinterface(CD_ISCOPE, "disableTryMode", MTD_SCOPE_VOID);
			}, catchCb -> catchCb.catchingAll(handlerCb -> {
				invalidateSlotCache();
				handlerCb.astore(exSlot);
				handlerCb.aload(SCOPE_SLOT);
				handlerCb.aload(exSlot);
				handlerCb.invokestatic(CD_RUNTIME, "enterCatch", MTD_ENTER_CATCH);
				if (catchBody != null) { emitStatements(handlerCb, catchBody, needResult); }
			}));
			invalidateSlotCache();
		}

		private void emitSwitch(final CodeBuilder cb, final IStatement stmt, final boolean needResult) {
			if (!(stmt instanceof IStatement.Switch sw) || sw.getSwitchValue() == null) {
				emitFallbackStatement(cb, stmt, "switch-malformed");
				return;
			}
			final IStatement[] matches = sw.getMatchStatements();
			if (matches != null) {
				for (final IStatement m : matches) {
					if (!(m instanceof AbstractStatementSequence mSeq) || !(m instanceof IStatement.Match)
							|| containsEscapedOrFallback(mSeq.getCommands())) {
						emitFallbackStatement(cb, stmt, "match-not-compilable");
						return;
					}
				}
			}
			final IStatement defStmt = sw.getDefaultStatement();
			final IStatement[] defBody;
			if (defStmt instanceof AbstractStatementSequence defSeq) {
				if (containsEscapedOrFallback(defSeq.getCommands())) {
					emitFallbackStatement(cb, stmt, "default-not-compilable");
					return;
				}
				defBody = defSeq.getCommands();
			} else if (defStmt != null) {
				emitFallbackStatement(cb, stmt, "default-not-a-sequence");
				return;
			} else {
				defBody = null;
			}

			final int swValSlot = allocLocal(JvmKind.REF);
			final int matchedSlot = allocLocal(JvmKind.BOOL);
			emitExprAs(cb, sw.getSwitchValue(), JvmKind.REF);
			cb.astore(swValSlot);
			cb.iconst_0();
			cb.istore(matchedSlot);
			invalidateSlotCache();

			final Label switchExit = cb.newLabel();
			loopStack.push(new LoopContext(null, switchExit, null, activeBranchFrames.size()));
			try {
				if (matches != null) {
					for (final IStatement m : matches) {
						final AbstractStatementSequence mSeq = (AbstractStatementSequence) m;
						final Label nextCase = cb.newLabel();
						invalidateSlotCache();
						if (IKeyword.MATCH.equals(m.getKeyword())) {
							final IExpression<?> mv = m.getFacet(IKeyword.VALUE);
							emitExprAs(cb, mv, JvmKind.REF);
							cb.aload(swValSlot);
							cb.invokestatic(CD_RUNTIME, "matchEquals", MTD_MATCH_EQUALS);
							cb.ifeq(nextCase);
						} else {
							emitLoadConst(cb, m, CD_ISTMT_MATCH);
							cb.aload(SCOPE_SLOT);
							cb.aload(swValSlot);
							cb.invokeinterface(CD_ISTMT_MATCH, "matches", MTD_MATCH_MATCHES);
							cb.ifeq(nextCase);
						}
						invalidateSlotCache();
						cb.iconst_1();
						cb.istore(matchedSlot);
						emitStatements(cb, mSeq.getCommands(), needResult);
						emitInterruptedBreak(cb, switchExit);
						cb.labelBinding(nextCase);
					}
				}
				if (defBody != null) {
					invalidateSlotCache();
					cb.iload(matchedSlot);
					cb.ifne(switchExit);
					emitStatements(cb, defBody, needResult);
				}
			} finally {
				loopStack.pop();
				invalidateSlotCache();
			}
			cb.labelBinding(switchExit);
		}

		/**
		 * Emits the interpreted-statement fallback stub for a statement the compiler declined (the compile-time
		 * reason is kept at the call sites to document why the statement is interpreted).
		 */
		private void emitFallbackStatement(final CodeBuilder cb, final IStatement stmt, final String reason) {
			invalidateSlotCache();
			final int resSlot = allocLocal(JvmKind.REF);
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, stmt, CD_ISTMT);
			cb.invokestatic(CD_RUNTIME, "execFallback", MTD_EXEC_FALLBACK);
			cb.astore(resSlot);
			final Label okLabel = cb.newLabel();
			cb.aload(resSlot);
			cb.invokestatic(CD_RUNTIME, "isExecutionFailed", MTD_IS_EXEC_FAILED);
			cb.ifeq(okLabel);
			emitEarlyExit(cb);
			cb.labelBinding(okLabel);
			cb.aload(resSlot);
			cb.astore(LAST_RESULT_SLOT);
			// A fallback statement (if/loop/do/ask/extension) may have triggered return, die, break, or continue.
			final Label noFlow = cb.newLabel();
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_ISCOPE, "interrupted", MTD_SCOPE_BOOL);
			cb.ifeq(noFlow);
			emitEarlyExit(cb);
			cb.labelBinding(noFlow);
		}

		// =====================================================================
		// Expression emission (unboxed JVM primitives wherever statically known)
		// =====================================================================

		private JvmKind inferExprKind(final IExpression<?> expr) {
			if (expr == null) return JvmKind.REF;
			if (expr instanceof IVarExpression<?> ve && ve.getCategory() == IVarExpression.Category.TEMP) {
				final LocalSlot slot = jvmLocals.get(ve.getName());
				if (slot != null) return slot.kind;
			}
			return JvmKind.ofType(expr.getGamlType());
		}

		/**
		 * Returns true when {@code expr} is guaranteed not to evaluate to {@code nil} at runtime, making primitive
		 * equality/inequality exact without risking {@code nil = 0} collapsing to {@code true}.
		 */
		private boolean isGuaranteedNonNull(final IExpression<?> expr) {
			if (expr == null) return false;
			if (isSafeCompileTimeConst(expr)) return expr.getConstValue() != null;
			if (expr instanceof IVarExpression<?> ve) {
				if (ve.isEach()) {
					final EachBinding b = findEachBinding(ve.getName());
					return b != null && b.kind != JvmKind.REF;
				}
				if (isDotVarAccess(ve)) {
					final IClass targetSpecies =
							resolveSpeciesForType(ve.getOwner().getGamlType(), ownerClass, modelSpecies);
					if (targetSpecies != null) {
						targetSpecies.getAttributeLayout();
						final IVariable ivar = targetSpecies.getVar(ve.getVar().literalValue());
						if (ivar != null) {
							if (ivar.getDirectBuiltinKind() == AttributeDeclaration.DIRECT_INDEX) return true;
							final byte sk = ivar.getSlotKind();
							return sk == AttributeLayout.SLOT_INT || sk == AttributeLayout.SLOT_DOUBLE
									|| sk == AttributeLayout.SLOT_BOOL;
						}
					}
					return false;
				}
				final IVarExpression.Category cat = ve.getCategory();
				if (cat == IVarExpression.Category.TEMP) return jvmLocals.containsKey(ve.getName());
				if (cat == IVarExpression.Category.AGENT && ownerClass != null) {
					if (soaActive) {
						final String vname = ve.getName();
						if (IKeyword.INDEX.equals(vname)) return true;
						if (IKeyword.GRID_X.equals(vname) || IKeyword.GRID_Y.equals(vname)) return soaNumColsSlot >= 0;
						if (IKeyword.GRID_VALUE.equals(vname)) return soaGridValueSlot >= 0;
					}
					final IVariable ivar = ownerClass.getVar(ve.getName());
					if (ivar != null) {
						if (ivar.getDirectBuiltinKind() == AttributeDeclaration.DIRECT_INDEX) return true;
						final byte sk = ivar.getSlotKind();
						return sk == AttributeLayout.SLOT_INT || sk == AttributeLayout.SLOT_DOUBLE
								|| sk == AttributeLayout.SLOT_BOOL;
					}
				}
				if (cat == IVarExpression.Category.GLOBAL && modelSpecies != null) {
					final IVariable ivar = modelSpecies.getVar(ve.getName());
					if (ivar != null) {
						final byte sk = ivar.getSlotKind();
						return sk == AttributeLayout.SLOT_INT || sk == AttributeLayout.SLOT_DOUBLE
								|| sk == AttributeLayout.SLOT_BOOL;
					}
				}
				return false;
			}
			if (expr instanceof IOperator<?> op) {
				final String n = op.getName();
				if ("sum".equals(n) || "mean".equals(n) || "sum_of".equals(n) || "mean_of".equals(n)
						|| "product_of".equals(n)) {
					final int tid = op.getGamlType() != null ? op.getGamlType().id() : IType.NONE;
					return tid == IType.INT || tid == IType.FLOAT;
				}
				return IKeyword.PLUS.equals(n) || IKeyword.MINUS.equals(n) || IKeyword.MULTIPLY.equals(n)
						|| IKeyword.DIVIDE.equals(n) || "div".equals(n) || "mod".equals(n) || "^".equals(n)
						|| "abs".equals(n) || "sqrt".equals(n) || "sin".equals(n) || "cos".equals(n) || "tan".equals(n)
						|| "min".equals(n) || "max".equals(n) || "floor".equals(n) || "ceil".equals(n)
						|| "round".equals(n) || "<".equals(n) || "<=".equals(n) || ">".equals(n) || ">=".equals(n)
						|| "and".equals(n) || "or".equals(n) || "not".equals(n) || "!".equals(n)
						|| "length".equals(n) || "empty".equals(n) || "count".equals(n)
						|| "one_matches".equals(n) || "all_match".equals(n) || "none_matches".equals(n);
			}
			return false;
		}

		void emitExprAs(final CodeBuilder cb, final IExpression<?> expr, final JvmKind targetKind) {
			final JvmKind actual = emitExpr(cb, expr, targetKind);
			convertKind(cb, actual, targetKind);
		}

		private JvmKind emitExpr(final CodeBuilder cb, final IExpression<?> expr, final JvmKind preferred) {
			if (expr == null) {
				cb.aconst_null();
				return JvmKind.REF;
			}

			// 1. Compile-time literal/unit constants (never fold operators or variables; operators may raise runtime
			// errors such as division by zero, and const variables read from initialized slots at runtime).
			if (isSafeCompileTimeConst(expr)) {
				final Object val = expr.getConstValue();
				if (val == null) {
					cb.aconst_null();
					return JvmKind.REF;
				}
				if (val instanceof Integer i) {
					cb.loadConstant(i.intValue());
					return JvmKind.INT;
				}
				if (val instanceof Double d) {
					cb.loadConstant(d.doubleValue());
					return JvmKind.DOUBLE;
				}
				if (val instanceof Boolean b) {
					if (b) { cb.iconst_1(); } else { cb.iconst_0(); }
					return JvmKind.BOOL;
				}
				if (val instanceof String s) {
					cb.loadConstant(s);
					return JvmKind.REF;
				}
				emitLoadConst(cb, val, CD_Object);
				return JvmKind.REF;
			}

			// 2. Variable expressions
			if (expr instanceof IVarExpression<?> ve) {
				if (ve.isEach()) {
					final EachBinding binding = findEachBinding(ve.getName());
					if (binding != null) {
						if (binding.kind == JvmKind.DOUBLE) {
							cb.dload(binding.elemSlot);
							return JvmKind.DOUBLE;
						}
						if (binding.kind == JvmKind.INT) {
							cb.iload(binding.elemSlot);
							return JvmKind.INT;
						}
						if (binding.kind == JvmKind.BOOL) {
							cb.iload(binding.elemSlot);
							return JvmKind.BOOL;
						}
						if (preferred == JvmKind.INT || preferred == JvmKind.DOUBLE || preferred == JvmKind.BOOL) {
							cb.aload(SCOPE_SLOT);
							cb.aload(binding.elemSlot);
							return switch (preferred) {
								case INT -> {
									cb.invokestatic(CD_RUNTIME, "toInt", MTD_TO_INT);
									yield JvmKind.INT;
								}
								case DOUBLE -> {
									cb.invokestatic(CD_RUNTIME, "toDouble", MTD_TO_DOUBLE);
									yield JvmKind.DOUBLE;
								}
								case BOOL -> {
									cb.invokestatic(CD_RUNTIME, "toBool", MTD_TO_BOOL);
									yield JvmKind.BOOL;
								}
								default -> JvmKind.REF;
							};
						}
						cb.aload(SCOPE_SLOT);
						cb.aload(binding.elemSlot);
						emitLoadConst(cb, ve.getGamlType(), CD_ITYPE);
						cb.invokestatic(CD_RUNTIME, "coerceEach", MTD_COERCE_EACH);
						return JvmKind.REF;
					}
					return emitFallbackExpr(cb, expr);
				}
				if (isDotVarAccess(ve)) {
					return emitDotRead(cb, ve, preferred);
				}
				final IVarExpression.Category cat = ve.getCategory();
				if (cat == IVarExpression.Category.SELF || cat == IVarExpression.Category.SUPER) {
					cb.aload(SELF_SLOT);
					return JvmKind.REF;
				}
				if (cat == IVarExpression.Category.MYSELF) {
					exprUsesScopeAgent = true;
					cb.aload(SCOPE_SLOT);
					cb.loadConstant(IKeyword.MYSELF);
					cb.invokeinterface(CD_ISCOPE, "getVarValue", MTD_SCOPE_GET_VAR);
					return JvmKind.REF;
				}
				if (cat == IVarExpression.Category.TEMP) {
					final LocalSlot slot = jvmLocals.get(ve.getName());
					if (slot != null) {
						loadLocal(cb, slot);
						return slot.kind;
					}
					exprUsesScopeAgent = true;
					cb.aload(SCOPE_SLOT);
					cb.loadConstant(ve.getName());
					cb.invokeinterface(CD_ISCOPE, "getVarValue", MTD_SCOPE_GET_VAR);
					return JvmKind.REF;
				}
				if (cat == IVarExpression.Category.AGENT && ownerClass != null) {
					if (soaActive) {
						final String vname = ve.getName();
						if (IKeyword.INDEX.equals(vname)) {
							cb.iload(soaIdxSlot);
							return JvmKind.INT;
						}
						if (IKeyword.GRID_X.equals(vname) && soaNumColsSlot >= 0) {
							cb.iload(soaIdxSlot);
							cb.iload(soaNumColsSlot);
							cb.irem();
							return JvmKind.INT;
						}
						if (IKeyword.GRID_Y.equals(vname) && soaNumColsSlot >= 0) {
							cb.iload(soaIdxSlot);
							cb.iload(soaNumColsSlot);
							cb.idiv();
							return JvmKind.INT;
						}
						if (IKeyword.GRID_VALUE.equals(vname) && soaGridValueSlot >= 0) {
							cb.aload(soaGridValueSlot);
							cb.iload(soaIdxSlot);
							cb.daload();
							return JvmKind.DOUBLE;
						}
						if (IKeyword.COLOR.equals(vname) && soaPixelsSlot >= 0) {
							cb.aload(soaPixelsSlot);
							cb.iload(soaIdxSlot);
							cb.iaload();
							cb.invokestatic(CD_RUNTIME, "rgbToColor", MTD_RGB_TO_COLOR);
							return JvmKind.REF;
						}
					}
					final IVariable ivar = ownerClass.getVar(ve.getName());
					if (ivar != null) {
						final byte directBuiltin = ivar.getDirectBuiltinKind();
						if (directBuiltin != AttributeDeclaration.DIRECT_NONE) {
							return emitDirectBuiltinRead(cb, directBuiltin, expr);
						}
						final byte sk = ivar.getSlotKind();
						if (sk != AttributeLayout.SLOT_NONE) {
							return emitSlottedAgentRead(cb, ownerClass, sk, ivar.getSlotIndex(), ivar.getSlotBitIndex(),
									expr);
						}
						if (ivar instanceof AttributeDeclaration ad && ad.getter == null && ad.isFunction()
								&& ad.getFunctionExpression() != null && (selfKnownMinimalAgent || typedSelfSlot >= 0)) {
							final JvmKind inlined = tryEmitInlinedSelfFunction(cb, ad, preferred);
							if (inlined != null) return inlined;
						}
					}
				}
				if (cat == IVarExpression.Category.GLOBAL && modelSpecies != null) {
					final IVariable ivar = modelSpecies.getVar(ve.getName());
					if (ivar != null) {
						if (ivar.getSlotKind() != AttributeLayout.SLOT_NONE) {
							return emitSlottedGlobalRead(cb, modelSpecies, ivar.getSlotKind(), ivar.getSlotIndex(),
									ivar.getSlotBitIndex(), expr);
						}
						if (!(ownerClass instanceof IExperimentSpecies)) {
							final byte globalBuiltin = ivar.getDirectBuiltinKind();
							if (globalBuiltin == AttributeDeclaration.DIRECT_SHAPE
									|| globalBuiltin == AttributeDeclaration.DIRECT_LOCATION) {
								exprUsesScopeAgent = true;
								cb.aload(SCOPE_SLOT);
								if (hoistedSimSlot >= 0) {
									cb.aload(hoistedSimSlot);
								} else {
									cb.aconst_null();
								}
								emitLoadConst(cb, modelSpecies, CD_ICLASS);
								emitLoadConst(cb, expr, CD_IEXPR);
								cb.invokestatic(CD_RUNTIME,
										globalBuiltin == AttributeDeclaration.DIRECT_SHAPE ? "readSimShape"
												: "readSimLocation",
										MTD_READ_SIM_CLOCK_OBJ);
								return JvmKind.REF;
							}
							final JvmKind clockKind = tryEmitGlobalClockRead(cb, ve.getName(), ivar, expr);
							if (clockKind != null) return clockKind;
							if (ivar instanceof AttributeDeclaration ad && ad.isFunction()
									&& ad.getFunctionExpression() != null) {
								if (ad.getter == null && ownerClass == modelSpecies) {
									final JvmKind inlined = tryEmitInlinedSelfFunction(cb, ad, preferred);
									if (inlined != null) return inlined;
								}
								return emitGlobalFunctionRead(cb, ad, expr, preferred);
							}
							// Non-slotted global (e.g. synthetic micro-species population or @getter global): read
							// directly via the hoisted simulation and compiled IVariable without GlobalVariableExpression.
							exprUsesScopeAgent = true;
							cb.aload(SCOPE_SLOT);
							if (hoistedSimSlot >= 0) {
								cb.aload(hoistedSimSlot);
							} else {
								cb.aconst_null();
							}
							emitLoadConst(cb, modelSpecies, CD_ICLASS);
							emitLoadConst(cb, ivar, CD_IVARIABLE);
							emitLoadConst(cb, expr, CD_IEXPR);
							cb.invokestatic(CD_RUNTIME, "readGlobalVar", MTD_READ_GLOBAL_VAR);
							return JvmKind.REF;
						}
					}
				}
				// Fallback variable evaluation
				return emitFallbackExpr(cb, expr);
			}

			// 3. Stage 3 direct GAML-to-GAML & Stage 5D direct primitive/skill action calls (must precede IOperator
			//    check since ActionCallOperator implements both IOperator and IExpression.ActionCall).
			if (expr instanceof IExpression.ActionCall ac) {
				exprUsesScopeAgent = true;
				final JvmKind directKind = tryEmitDirectActionCall(cb, ac);
				if (directKind != null) return directKind;
				final JvmKind primKind = tryEmitPrimitiveActionCall(cb, ac);
				if (primKind != null) return primKind;
			}

			// 4. List & Map literal expressions (must precede IOperator since ListExpression/MapExpression implement
			//    IOperator).
			if (expr instanceof IExpression.List listExpr) {
				final IExpression<?>[] elems = listExpr.getElements();
				if (elems != null && elems.length <= MAX_INLINED_LITERAL_ENTRIES) {
					return emitListLiteral(cb, listExpr, elems);
				}
			}
			if (expr instanceof IExpression.Map mapExpr) {
				final IExpression<?>[] keys = mapExpr.getKeys();
				final IExpression<?>[] vals = mapExpr.getValues();
				if (keys != null && vals != null && keys.length == vals.length
						&& keys.length <= MAX_INLINED_LITERAL_ENTRIES) {
					return emitMapLiteral(cb, mapExpr, keys, vals);
				}
			}

			// 5. Operators (inlined primitive opcodes + Stage 4A/5 specialized iterators + Stage 6A generic compiled-
			//    body iterators + direct IGamaGetter fallback)
			if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto) {
				final JvmKind inlined = tryEmitInlinedOperator(cb, op, proto, preferred);
				if (inlined != null) return inlined;
				if (proto.isIterator()) {
					final JvmKind iterRes = tryEmitIteratorOperator(cb, op, proto);
					if (iterRes != null) return iterRes;
					final JvmKind foldRes = tryEmitFoldOperator(cb, op, proto);
					if (foldRes != null) return foldRes;
					final JvmKind genericIterRes = tryEmitGenericIteratorOperator(cb, op, proto);
					if (genericIterRes != null) return genericIterRes;
				} else {
					final JvmKind helperRes = tryEmitDirectGetterOperator(cb, op, proto);
					if (helperRes != null) return helperRes;
				}
			}

			return emitFallbackExpr(cb, expr);
		}

		private EachBinding findEachBinding(final String name) {
			if (name == null) return null;
			for (final EachBinding b : eachStack) {
				if (name.equals(b.name)) return b;
			}
			return null;
		}

		/** Emits a Stage 4A compiled dot-attribute read ({@code owner.attr}) with monomorphic slot fast path. */
		private JvmKind emitDotRead(final CodeBuilder cb, final IVarExpression<?> ve, final JvmKind preferred) {
			final IExpression<?> ownerExpr = ve.getOwner();
			final IExpression<?> attrExpr = ve.getVar();
			final int targetSlot;
			final boolean ownerIsEach;
			// Fast path: when owner is a compiled 'each' variable, read elemSlot directly without coerceEach()
			// since readDot*Slot / readDotFallback already verify the runtime species/interface.
			if (ownerExpr instanceof IVarExpression<?> ove && ove.isEach()) {
				final EachBinding binding = findEachBinding(ove.getName());
				if (binding != null && binding.kind == JvmKind.REF) {
					targetSlot = binding.elemSlot;
					ownerIsEach = true;
				} else {
					targetSlot = allocLocal(JvmKind.REF);
					emitExprAs(cb, ownerExpr, JvmKind.REF);
					cb.astore(targetSlot);
					ownerIsEach = false;
				}
			} else {
				targetSlot = allocLocal(JvmKind.REF);
				emitExprAs(cb, ownerExpr, JvmKind.REF);
				cb.astore(targetSlot);
				ownerIsEach = false;
			}

			final IClass targetSpecies = resolveSpeciesForType(ownerExpr.getGamlType(), ownerClass, modelSpecies);
			if (targetSpecies != null) {
				targetSpecies.getAttributeLayout();
				final IVariable ivar = targetSpecies.getVar(attrExpr.literalValue());
				if (ivar != null) {
					final byte directBuiltin = ivar.getDirectBuiltinKind();
					if (directBuiltin != AttributeDeclaration.DIRECT_NONE) {
						cb.aload(SCOPE_SLOT);
						cb.aload(targetSlot);
						emitLoadConst(cb, attrExpr, CD_IEXPR);
						return switch (directBuiltin) {
							case AttributeDeclaration.DIRECT_LOCATION -> {
								cb.invokestatic(CD_RUNTIME, "readDotLocation", MTD_READ_DOT_BUILTIN_OBJ);
								yield JvmKind.REF;
							}
							case AttributeDeclaration.DIRECT_SHAPE -> {
								cb.invokestatic(CD_RUNTIME, "readDotShape", MTD_READ_DOT_BUILTIN_OBJ);
								yield JvmKind.REF;
							}
							case AttributeDeclaration.DIRECT_INDEX -> {
								cb.invokestatic(CD_RUNTIME, "readDotIndex", MTD_READ_DOT_BUILTIN_INT);
								yield JvmKind.INT;
							}
							case AttributeDeclaration.DIRECT_NAME -> {
								cb.invokestatic(CD_RUNTIME, "readDotName", MTD_READ_DOT_BUILTIN_OBJ);
								yield JvmKind.REF;
							}
							case AttributeDeclaration.DIRECT_HOST -> {
								cb.invokestatic(CD_RUNTIME, "readDotHost", MTD_READ_DOT_BUILTIN_OBJ);
								yield JvmKind.REF;
							}
							default -> {
								cb.invokestatic(CD_RUNTIME, "readDotFallback", MTD_READ_DOT_BUILTIN_OBJ);
								yield JvmKind.REF;
							}
						};
					}
					final byte sk = ivar.getSlotKind();
					if (sk != AttributeLayout.SLOT_NONE) {
						final long dotKey = ownerIsEach ? dotSlotKey(targetSlot, sk, ivar.getSlotIndex()) : 0L;
						if (ownerIsEach) {
							final LocalSlot cached = bbSlotCache.get(dotKey);
							if (cached != null) {
								loadLocal(cb, cached);
								return cached.kind;
							}
						}
						// #10: Emit monomorphic MinimalAgent check + get*Slot inline at the call site so HotSpot C2
						// can build a per-site inline cache (inlining GenAgent$N.get*Slot to a single getfield and
						// CSE-ing repeated species/dead checks on the same 'each' variable) instead of sharing one
						// megamorphic BytecodeRuntime.readDot*Slot call site across all species.
						final Label slow = cb.newLabel();
						final Label done = cb.newLabel();
						final int maSlot = allocLocal(JvmKind.REF);
						cb.aload(targetSlot);
						cb.instanceOf(CD_MINIMAL_AGENT);
						cb.ifeq(slow);
						cb.aload(targetSlot);
						cb.checkcast(CD_MINIMAL_AGENT);
						cb.astore(maSlot);
						cb.aload(maSlot);
						cb.invokevirtual(CD_MINIMAL_AGENT, "getSpecies", MTD_MA_GET_SPECIES);
						emitLoadConst(cb, targetSpecies, CD_ICLASS);
						cb.if_acmpne(slow);
						cb.aload(maSlot);
						cb.invokevirtual(CD_MINIMAL_AGENT, "dead", MTD_AGENT_DEAD);
						cb.ifne(slow);
						cb.aload(maSlot);
						cb.loadConstant(ivar.getSlotBitIndex());
						cb.invokevirtual(CD_MINIMAL_AGENT, "isSlotInitialized", MTD_MA_IS_SLOT_INIT);
						cb.ifeq(slow);
						cb.aload(maSlot);
						cb.loadConstant(ivar.getSlotIndex());
						final JvmKind resKind = switch (sk) {
							case AttributeLayout.SLOT_INT -> {
								cb.invokevirtual(CD_MINIMAL_AGENT, "getIntSlot", MTD_MA_GET_INT_SLOT);
								yield JvmKind.INT;
							}
							case AttributeLayout.SLOT_DOUBLE -> {
								cb.invokevirtual(CD_MINIMAL_AGENT, "getDoubleSlot", MTD_MA_GET_DOUBLE_SLOT);
								yield JvmKind.DOUBLE;
							}
							case AttributeLayout.SLOT_BOOL -> {
								cb.invokevirtual(CD_MINIMAL_AGENT, "getBoolSlot", MTD_MA_GET_BOOL_SLOT);
								yield JvmKind.BOOL;
							}
							default -> {
								cb.invokevirtual(CD_MINIMAL_AGENT, "getObjSlot", MTD_MA_GET_OBJ_SLOT);
								yield JvmKind.REF;
							}
						};
						cb.goto_(done);
						cb.labelBinding(slow);
						cb.aload(SCOPE_SLOT);
						cb.aload(targetSlot);
						emitLoadConst(cb, targetSpecies, CD_ICLASS);
						cb.loadConstant(ivar.getSlotIndex());
						cb.loadConstant(ivar.getSlotBitIndex());
						emitLoadConst(cb, attrExpr, CD_IEXPR);
						switch (sk) {
							case AttributeLayout.SLOT_INT -> cb.invokestatic(CD_RUNTIME, "readDotIntSlot",
									MTD_READ_DOT_INT);
							case AttributeLayout.SLOT_DOUBLE -> cb.invokestatic(CD_RUNTIME, "readDotDoubleSlot",
									MTD_READ_DOT_DOUBLE);
							case AttributeLayout.SLOT_BOOL -> cb.invokestatic(CD_RUNTIME, "readDotBoolSlot",
									MTD_READ_DOT_BOOL);
							default -> cb.invokestatic(CD_RUNTIME, "readDotObjSlot", MTD_READ_DOT_OBJ);
						}
						cb.labelBinding(done);
						return ownerIsEach ? cacheSlotValue(cb, dotKey, resKind) : resKind;
					}
					// Non-slotted attribute (e.g. '->' function variable or getter): inline pure function: attributes
					// directly at the call site behind a monomorphic MinimalAgent check (avoiding readDot*Var ->
					// AttributeDeclaration -> GamlExpr -> read*Slot indirection), or fall back to direct IVariable read.
					exprUsesScopeAgent = true;
					invalidateSlotCache();
					if (ivar instanceof AttributeDeclaration ad && ad.getter == null && ad.isFunction()
							&& ad.getFunctionExpression() != null) {
						final JvmKind inlinedFn =
								tryEmitInlinedDotFunction(cb, targetSlot, targetSpecies, ad, attrExpr, preferred);
						if (inlinedFn != null) return inlinedFn;
					}
					if (ivar instanceof AttributeDeclaration ad && ad.isFunction()
							&& ad.getFunctionExpression() != null) {
						final int retTypeId = ivar.getType() != null ? ivar.getType().id() : IType.NONE;
						final boolean fnNonNull = isGuaranteedNonNull(ad.getFunctionExpression());
						if (retTypeId == IType.FLOAT && (preferred == JvmKind.DOUBLE || fnNonNull)) {
							cb.aload(SCOPE_SLOT);
							cb.aload(targetSlot);
							emitLoadConst(cb, targetSpecies, CD_ICLASS);
							emitLoadConst(cb, ad, CD_ATTR_DECL);
							emitLoadConst(cb, attrExpr, CD_IEXPR);
							cb.invokestatic(CD_RUNTIME, "readDotDoubleVar", MTD_READ_DOT_DOUBLE_VAR);
							return JvmKind.DOUBLE;
						}
						if (retTypeId == IType.INT && (preferred == JvmKind.INT || fnNonNull)) {
							cb.aload(SCOPE_SLOT);
							cb.aload(targetSlot);
							emitLoadConst(cb, targetSpecies, CD_ICLASS);
							emitLoadConst(cb, ad, CD_ATTR_DECL);
							emitLoadConst(cb, attrExpr, CD_IEXPR);
							cb.invokestatic(CD_RUNTIME, "readDotIntVar", MTD_READ_DOT_INT_VAR);
							return JvmKind.INT;
						}
						if (retTypeId == IType.BOOL && (preferred == JvmKind.BOOL || fnNonNull)) {
							cb.aload(SCOPE_SLOT);
							cb.aload(targetSlot);
							emitLoadConst(cb, targetSpecies, CD_ICLASS);
							emitLoadConst(cb, ad, CD_ATTR_DECL);
							emitLoadConst(cb, attrExpr, CD_IEXPR);
							cb.invokestatic(CD_RUNTIME, "readDotBoolVar", MTD_READ_DOT_BOOL_VAR);
							return JvmKind.BOOL;
						}
					}
					cb.aload(SCOPE_SLOT);
					cb.aload(targetSlot);
					emitLoadConst(cb, targetSpecies, CD_ICLASS);
					emitLoadConst(cb, ivar, CD_IVARIABLE);
					emitLoadConst(cb, attrExpr, CD_IEXPR);
					cb.invokestatic(CD_RUNTIME, "readDotVar", MTD_READ_DOT_VAR);
					return JvmKind.REF;
				}
			}

			exprUsesScopeAgent = true;
			invalidateSlotCache();
			cb.aload(SCOPE_SLOT);
			cb.aload(targetSlot);
			emitLoadConst(cb, attrExpr, CD_IEXPR);
			cb.invokestatic(CD_RUNTIME, "readDotFallback", MTD_READ_DOT_BUILTIN_OBJ);
			return JvmKind.REF;
		}

		/**
		 * Checks whether {@code expr} can be safely inlined at a caller's dot-read site without pushing the target
		 * agent onto {@code scope}: allows only constants, slotted/builtin/pure-function reads on {@code targetSpecies}
		 * (or globals), and pure operators that never read {@code scope.getAgent()}, caller locals, {@code each}, or
		 * {@code myself}.
		 */
		private boolean isPureInlinableDotFuncExpr(final IExpression<?> expr, final IClass targetSpecies,
				final int depth) {
			if (expr == null || depth > 12) return false;
			if (isSafeCompileTimeConst(expr)) return true;
			if (expr instanceof IVarExpression<?> ve) {
				if (isDotVarAccess(ve)) {
					final IExpression<?> owner = ve.getOwner();
					if (!isPureInlinableDotFuncExpr(owner, targetSpecies, depth + 1)) return false;
					final IClass subSpecies = resolveSpeciesForType(owner.getGamlType(), targetSpecies, modelSpecies);
					if (subSpecies == null) return false;
					subSpecies.getAttributeLayout();
					final IVariable subVar = subSpecies.getVar(ve.getVar().literalValue());
					if (subVar == null) return false;
					if (subVar.getDirectBuiltinKind() != AttributeDeclaration.DIRECT_NONE
							|| subVar.getSlotKind() != AttributeLayout.SLOT_NONE)
						return true;
					if (subVar instanceof AttributeDeclaration subAd && subAd.getter == null && subAd.isFunction()
							&& subAd.getFunctionExpression() != null && !inliningFunctions.contains(subAd)
							&& inlineDepth + 1 < MAX_INLINE_DEPTH) {
						inliningFunctions.add(subAd);
						try {
							return isPureInlinableDotFuncExpr(subAd.getFunctionExpression(), subSpecies, depth + 1);
						} finally {
							inliningFunctions.remove(subAd);
						}
					}
					return false;
				}
				final IVarExpression.Category cat = ve.getCategory();
				if (cat == IVarExpression.Category.SELF) return true;
				if (cat == IVarExpression.Category.AGENT) {
					final IVariable v = targetSpecies.getVar(ve.getName());
					if (v == null) return false;
					if (v.getDirectBuiltinKind() != AttributeDeclaration.DIRECT_NONE
							|| v.getSlotKind() != AttributeLayout.SLOT_NONE)
						return true;
					if (v instanceof AttributeDeclaration subAd && subAd.getter == null && subAd.isFunction()
							&& subAd.getFunctionExpression() != null && !inliningFunctions.contains(subAd)
							&& inlineDepth + 1 < MAX_INLINE_DEPTH) {
						inliningFunctions.add(subAd);
						try {
							return isPureInlinableDotFuncExpr(subAd.getFunctionExpression(), targetSpecies, depth + 1);
						} finally {
							inliningFunctions.remove(subAd);
						}
					}
					return false;
				}
				if (cat == IVarExpression.Category.GLOBAL && modelSpecies != null) {
					final IVariable v = modelSpecies.getVar(ve.getName());
					return v != null && v.getSlotKind() != AttributeLayout.SLOT_NONE;
				}
				return false;
			}
			if (expr instanceof IExpression.ActionCall || expr instanceof IExpression.List
					|| expr instanceof IExpression.Map)
				return false;
			if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto) {
				if (proto.isIterator()) return false;
				final String name = op.getName();
				if (name == null) return false;
				final int arity = proto.getSignature() != null ? proto.getSignature().size() : 0;
				if ("sum".equals(name) || "mean".equals(name)) {
					if (arity != 1) return false;
					final IExpression<?> a0 = op.arg(0);
					if (a0 instanceof IVarExpression<?> ve && isDotVarAccess(ve)
							&& "values".equals(ve.getVar().literalValue()) && ve.getOwner() != null
							&& ve.getOwner().getGamlType() != null && ve.getOwner().getGamlType().id() == IType.MAP)
						return isPureInlinableDotFuncExpr(ve.getOwner(), targetSpecies, depth + 1);
					if (a0 instanceof IOperator<?> valOp && "values".equals(valOp.getName())
							&& valOp.getPrototype() instanceof IArtefact.Operator vp && vp.getSignature() != null
							&& vp.getSignature().size() == 1 && valOp.arg(0) != null
							&& valOp.arg(0).getGamlType() != null && valOp.arg(0).getGamlType().id() == IType.MAP)
						return isPureInlinableDotFuncExpr(valOp.arg(0), targetSpecies, depth + 1);
					return isPureInlinableDotFuncExpr(a0, targetSpecies, depth + 1);
				}
				if ("internal_at".equals(name) && arity == 2 && op.arg(1) instanceof IExpression.List idxList) {
					if (!isPureInlinableDotFuncExpr(op.arg(0), targetSpecies, depth + 1)) return false;
					final IExpression<?>[] elems = idxList.getElements();
					if (elems == null || elems.length == 0 || elems.length > 2) return false;
					for (final IExpression<?> elem : elems) {
						if (!isPureInlinableDotFuncExpr(elem, targetSpecies, depth + 1)) return false;
					}
					return true;
				}
				if (!switch (name) {
					case "+", "-", "*", "/", "^", "div", "mod", "=", "!=", "<", ">", "<=", ">=", "and", "or", "not",
							"!", "?", ":", "abs", "sqrt", "sin", "cos", "tan", "asin", "acos", "atan", "exp", "ln",
							"log", "floor", "ceil", "round", "int", "float", "bool", "string", "min", "max", "length",
							"empty", "first", "first_of", "last", "last_of", IKeyword.AT, "@", "contains",
							"contains_key" -> true;
					default -> false;
				})
					return false;
				if (arity <= 0) return false;
				for (int i = 0; i < arity; i++) {
					if (!isPureInlinableDotFuncExpr(op.arg(i), targetSpecies, depth + 1)) return false;
				}
				return true;
			}
			return false;
		}

		private JvmKind resolveInlinedFunctionResultKind(final AttributeDeclaration ad, final IExpression<?> fnExpr,
				final JvmKind preferred) {
			final int retTypeId = ad.getType() != null ? ad.getType().id() : IType.NONE;
			final boolean fnNonNull = isGuaranteedNonNull(fnExpr);
			if (retTypeId == IType.FLOAT && (preferred == JvmKind.DOUBLE || fnNonNull)) return JvmKind.DOUBLE;
			if (retTypeId == IType.INT && (preferred == JvmKind.INT || fnNonNull)) return JvmKind.INT;
			if (retTypeId == IType.BOOL && (preferred == JvmKind.BOOL || fnNonNull)) return JvmKind.BOOL;
			// Boxed REF return requires matching GAML type so no implicit coercion is skipped.
			if (fnExpr.getGamlType() != null && ad.getType() != null && fnExpr.getGamlType().id() == retTypeId)
				return JvmKind.REF;
			return null;
		}

		/**
		 * Inlines a pure {@code function:} ({@code ->}) attribute directly into the caller's {@code emitDotRead} site
		 * behind a monomorphic {@code MinimalAgent} + species + liveness guard, avoiding the
		 * {@code readDot*Var -> AttributeDeclaration -> GamlExpr -> read*Slot} call chain.
		 */
		private JvmKind tryEmitInlinedDotFunction(final CodeBuilder cb, final int targetSlot,
				final IClass targetSpecies, final AttributeDeclaration ad, final IExpression<?> attrExpr,
				final JvmKind preferred) {
			if (inlineDepth >= MAX_INLINE_DEPTH || inliningFunctions.contains(ad)) return null;
			final IExpression<?> fnExpr = ad.getFunctionExpression();
			if (fnExpr == null) return null;
			final IClass prevOwner = ownerClass;
			final JvmKind resKind;
			final boolean pure;
			ownerClass = targetSpecies;
			inliningFunctions.add(ad);
			try {
				resKind = resolveInlinedFunctionResultKind(ad, fnExpr, preferred);
				pure = resKind != null && isPureInlinableDotFuncExpr(fnExpr, targetSpecies, 0);
			} finally {
				inliningFunctions.remove(ad);
				ownerClass = prevOwner;
			}
			if (!pure) return null;

			final Label slow = cb.newLabel();
			final Label done = cb.newLabel();
			final int maSlot = allocLocal(JvmKind.REF);
			cb.aload(targetSlot);
			cb.instanceOf(CD_MINIMAL_AGENT);
			cb.ifeq(slow);
			cb.aload(targetSlot);
			cb.checkcast(CD_MINIMAL_AGENT);
			cb.astore(maSlot);
			cb.aload(maSlot);
			cb.invokevirtual(CD_MINIMAL_AGENT, "getSpecies", MTD_MA_GET_SPECIES);
			emitLoadConst(cb, targetSpecies, CD_ICLASS);
			cb.if_acmpne(slow);
			cb.aload(maSlot);
			cb.invokevirtual(CD_MINIMAL_AGENT, "dead", MTD_AGENT_DEAD);
			cb.ifne(slow);

			// Emit fnExpr directly with SELF_SLOT bound to the verified MinimalAgent (maSlot).
			final int prevSelf = SELF_SLOT;
			final boolean prevKnownMA = selfKnownMinimalAgent;
			final int prevMaSlot = selfMinimalAgentSlot;
			final ClassDesc prevInlineClass = inlineAgentClass;
			final ClassDesc prevInlineBase = inlineAgentBase;
			final int prevTypedSelf = typedSelfSlot;
			final boolean prevSoa = soaActive;
			invalidateSlotCache();
			ownerClass = targetSpecies;
			SELF_SLOT = maSlot;
			selfKnownMinimalAgent = true;
			selfMinimalAgentSlot = -1;
			inlineAgentClass = null;
			inlineAgentBase = null;
			typedSelfSlot = -1;
			soaActive = false;
			inlineDepth++;
			inliningFunctions.add(ad);
			try {
				emitExprAs(cb, fnExpr, resKind);
			} finally {
				inliningFunctions.remove(ad);
				inlineDepth--;
				ownerClass = prevOwner;
				SELF_SLOT = prevSelf;
				selfKnownMinimalAgent = prevKnownMA;
				selfMinimalAgentSlot = prevMaSlot;
				inlineAgentClass = prevInlineClass;
				inlineAgentBase = prevInlineBase;
				typedSelfSlot = prevTypedSelf;
				soaActive = prevSoa;
				invalidateSlotCache();
			}
			cb.goto_(done);

			cb.labelBinding(slow);
			cb.aload(SCOPE_SLOT);
			cb.aload(targetSlot);
			emitLoadConst(cb, targetSpecies, CD_ICLASS);
			switch (resKind) {
				case DOUBLE -> {
					emitLoadConst(cb, ad, CD_ATTR_DECL);
					emitLoadConst(cb, attrExpr, CD_IEXPR);
					cb.invokestatic(CD_RUNTIME, "readDotDoubleVar", MTD_READ_DOT_DOUBLE_VAR);
				}
				case INT -> {
					emitLoadConst(cb, ad, CD_ATTR_DECL);
					emitLoadConst(cb, attrExpr, CD_IEXPR);
					cb.invokestatic(CD_RUNTIME, "readDotIntVar", MTD_READ_DOT_INT_VAR);
				}
				case BOOL -> {
					emitLoadConst(cb, ad, CD_ATTR_DECL);
					emitLoadConst(cb, attrExpr, CD_IEXPR);
					cb.invokestatic(CD_RUNTIME, "readDotBoolVar", MTD_READ_DOT_BOOL_VAR);
				}
				default -> {
					emitLoadConst(cb, ad, CD_IVARIABLE);
					emitLoadConst(cb, attrExpr, CD_IEXPR);
					cb.invokestatic(CD_RUNTIME, "readDotVar", MTD_READ_DOT_VAR);
				}
			}
			cb.labelBinding(done);
			return resKind;
		}

		/** Inlines a pure {@code function:} attribute read on {@code self} when exact species is already proven. */
		private JvmKind tryEmitInlinedSelfFunction(final CodeBuilder cb, final AttributeDeclaration ad,
				final JvmKind preferred) {
			if (inlineDepth >= MAX_INLINE_DEPTH || inliningFunctions.contains(ad)) return null;
			final IExpression<?> fnExpr = ad.getFunctionExpression();
			if (fnExpr == null) return null;
			final JvmKind resKind = resolveInlinedFunctionResultKind(ad, fnExpr, preferred);
			if (resKind == null) return null;
			inliningFunctions.add(ad);
			final boolean pure;
			try {
				pure = isPureInlinableDotFuncExpr(fnExpr, ownerClass, 0);
			} finally {
				inliningFunctions.remove(ad);
			}
			if (!pure) return null;
			inlineDepth++;
			inliningFunctions.add(ad);
			try {
				emitExprAs(cb, fnExpr, resKind);
			} finally {
				inliningFunctions.remove(ad);
				inlineDepth--;
			}
			return resKind;
		}

		private JvmKind emitListLiteral(final CodeBuilder cb, final IExpression.List listExpr,
				final IExpression<?>[] elems) {
			final int listSlot = allocLocal(JvmKind.REF);
			final IType<?> listType = listExpr.getGamlType();
			final int ctId = listType != null && listType.getContentType() != null
					? listType.getContentType().id() : IType.NONE;
			emitLoadConst(cb, listType, CD_ITYPE);
			cb.loadConstant(elems.length);
			cb.invokestatic(CD_RUNTIME, "createListWithType", MTD_CREATE_TYPED_LIST);
			cb.astore(listSlot);
			for (final IExpression<?> e : elems) {
				if (e == null) { continue; }
				final int eTypeId = e.getGamlType() != null ? e.getGamlType().id() : IType.NONE;
				if (ctId == IType.INT && eTypeId == IType.INT) {
					cb.aload(listSlot);
					emitExprAs(cb, e, JvmKind.INT);
					cb.invokestatic(CD_RUNTIME, "listAddInt", MTD_LIST_ADD_INT);
				} else if (ctId == IType.FLOAT && (eTypeId == IType.FLOAT || eTypeId == IType.INT)) {
					// Widen int elements of list<float> literals directly to double so GamaFloatList stays primitive
					// instead of spilling to Object[] and boxing every subsequent double.
					cb.aload(listSlot);
					emitExprAs(cb, e, JvmKind.DOUBLE);
					cb.invokestatic(CD_RUNTIME, "listAddDouble", MTD_LIST_ADD_DOUBLE);
				} else {
					cb.aload(listSlot);
					emitExprAs(cb, e, JvmKind.REF);
					cb.invokeinterface(CD_ILIST, "add", MTD_LIST_ADD);
					cb.pop();
				}
			}
			cb.aload(listSlot);
			return JvmKind.REF;
		}

		private JvmKind emitMapLiteral(final CodeBuilder cb, final IExpression.Map mapExpr, final IExpression<?>[] keys,
				final IExpression<?>[] vals) {
			final int mapSlot = allocLocal(JvmKind.REF);
			emitLoadConst(cb, mapExpr.getGamlType(), CD_ITYPE);
			cb.loadConstant(keys.length);
			cb.invokestatic(CD_RUNTIME, "createMapWithType", MTD_CREATE_MAP_TYPE);
			cb.astore(mapSlot);
			for (int i = 0; i < keys.length; i++) {
				if (keys[i] == null || vals[i] == null) {
					emitLoadConst(cb, mapExpr.getGamlType(), CD_ITYPE);
					cb.iconst_0();
					cb.invokestatic(CD_RUNTIME, "createMapWithType", MTD_CREATE_MAP_TYPE);
					return JvmKind.REF;
				}
				cb.aload(mapSlot);
				emitExprAs(cb, keys[i], JvmKind.REF);
				emitExprAs(cb, vals[i], JvmKind.REF);
				cb.invokeinterface(CD_IMAP, "put", MTD_MAP_PUT);
				cb.pop();
			}
			cb.aload(mapSlot);
			return JvmKind.REF;
		}

		/**
		 * Stage 4A compiled GAML iterator operators ({@code where}/{@code select}, {@code collect}, {@code count},
		 * {@code first_with}, {@code one_matches}, {@code all_match}, {@code none_matches}, {@code sum_of},
		 * {@code with_max_of}, {@code with_min_of}). Keeps {@code each} in a pure JVM local slot unless a fallback
		 * sub-expression inside the body requires {@code scope.setEach(eachName, elem)}.
		 */
		private JvmKind tryEmitIteratorOperator(final CodeBuilder cb, final IOperator<?> op,
				final IArtefact.Operator proto) {
			final IteratorKind kind = resolveIteratorKind(op, proto);
			if (kind == null) return null;
			return emitIteratorCore(cb, kind, extractIteratorEachName(op), op.arg(1), null, op.arg(2), IType.NONE);
		}

		/**
		 * Shared iterator lowering core supporting both standalone iterators and fused pipelines ({@code length(c where p)},
		 * {@code sum(c collect e)}, {@code sum((c where p) collect e)}, {@code mean(c collect e)}).
		 */
		private JvmKind emitIteratorCore(final CodeBuilder cb, final IteratorKind kind, final String eachName,
				final IExpression<?> containerExpr, final IExpression<?> filterExpr, final IExpression<?> bodyExpr,
				final int forcedRetId) {
			final boolean syncScopeEach = bodyNeedsScopeEach(bodyExpr, eachName, ownerClass, modelSpecies)
					|| (filterExpr != null && bodyNeedsScopeEach(filterExpr, eachName, ownerClass, modelSpecies));
			if (syncScopeEach) { exprUsesScopeAgent = true; }

			// Hoist scope.getSimulation() once before the loop when any global slot is read inside the body/filter.
			final int prevSimSlot = this.hoistedSimSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& (exprUsesGlobalSlot(bodyExpr, modelSpecies) || exprUsesGlobalSlot(filterExpr, modelSpecies))) {
				this.hoistedSimSlot = emitHoistSimulation(cb, true);
			}
			// Hoist hashCode() of loop-invariant REF local keys used in map[k] numeric lookups inside the body/filter.
			final List<Integer> newlyHoistedHashes = hoistLoopMapKeyHashes(cb, bodyExpr, filterExpr);
			try {

			// Evaluate and null-check source container
			final int objSlot = allocLocal(JvmKind.REF);
			final int arrSlot = allocLocal(JvmKind.REF);
			final int listSlot = allocLocal(JvmKind.REF);
			final int iterSlot = allocLocal(JvmKind.REF);
			final int idxSlot = allocLocal(JvmKind.INT);
			final int lenSlot = allocLocal(JvmKind.INT);
			final int modeSlot = allocLocal(JvmKind.INT);
			final int elemSlot = allocLocal(JvmKind.REF);

			final IExpression<?> mapKeysOwner = resolveMapKeysOwner(containerExpr);
			final boolean fuseMapKeys = mapKeysOwner != null && !exprHasActionCall(bodyExpr)
					&& !exprHasActionCall(filterExpr);
			cb.aload(SCOPE_SLOT);
			if (fuseMapKeys) {
				cb.aload(SCOPE_SLOT);
				emitExprAs(cb, mapKeysOwner, JvmKind.REF);
				cb.invokestatic(CD_RUNTIME, "mapKeysIterable", MTD_MAP_KEYS_ITER);
			} else {
				emitExprAs(cb, containerExpr, JvmKind.REF);
			}
			cb.invokestatic(CD_RUNTIME, "requireContainer", MTD_REQUIRE_CONTAINER);
			cb.astore(objSlot);

			// Initialize container iteration locals so StackMapTable frames stay well-typed across all branches.
			cb.aconst_null();
			cb.astore(arrSlot);
			cb.aconst_null();
			cb.astore(listSlot);
			cb.aconst_null();
			cb.astore(iterSlot);
			cb.aconst_null();
			cb.astore(elemSlot);
			cb.iconst_0();
			cb.istore(idxSlot);
			cb.iconst_0();
			cb.istore(lenSlot);

			final Label tryList = cb.newLabel();
			final Label tryIter = cb.newLabel();
			final Label containerReady = cb.newLabel();

			// Mode 0: IPopulation / ISpecies -> IShape[]
			cb.aload(SCOPE_SLOT);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "extractOverArray", MTD_EXTRACT_OVER_ARRAY);
			cb.dup();
			cb.astore(arrSlot);
			cb.ifnull(tryList);
			cb.aload(arrSlot);
			cb.arraylength();
			cb.istore(lenSlot);
			cb.iconst_0();
			cb.istore(modeSlot);
			cb.goto_(containerReady);

			// Mode 1: RandomAccess List
			cb.labelBinding(tryList);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "extractRandomAccessList", MTD_EXTRACT_RA_LIST);
			cb.dup();
			cb.astore(listSlot);
			cb.ifnull(tryIter);
			cb.aload(listSlot);
			cb.invokeinterface(CD_LIST, "size", MTD_LIST_SIZE);
			cb.istore(lenSlot);
			cb.iconst_1();
			cb.istore(modeSlot);
			cb.goto_(containerReady);

			// Mode 2: General Iterable
			cb.labelBinding(tryIter);
			cb.aload(SCOPE_SLOT);
			cb.aload(objSlot);
			cb.invokestatic(CD_RUNTIME, "toIterable", MTD_TO_ITERABLE);
			cb.invokeinterface(CD_ITERABLE, "iterator", MTD_ITERATOR);
			cb.astore(iterSlot);
			cb.loadConstant(16);
			cb.istore(lenSlot);
			cb.iconst_2();
			cb.istore(modeSlot);

			cb.labelBinding(containerReady);

			// Allocate and initialize operator-specific result accumulator BEFORE any try/finally wrapper.
			final JvmKind numKind = (forcedRetId == IType.INT
					|| (forcedRetId == IType.NONE && bodyExpr.getGamlType().id() == IType.INT))
							? JvmKind.INT : JvmKind.DOUBLE;
			final JvmKind sortKeyKind = kind == IteratorKind.SORT_BY
					? (bodyExpr.getGamlType() != null && bodyExpr.getGamlType().id() == IType.INT ? JvmKind.INT
							: bodyExpr.getGamlType() != null && bodyExpr.getGamlType().id() == IType.FLOAT
									? JvmKind.DOUBLE : JvmKind.REF)
					: JvmKind.REF;
			final ClassDesc sortBufDesc = sortKeyKind == JvmKind.INT ? CD_INT_SORT_BUF
					: sortKeyKind == JvmKind.DOUBLE ? CD_DBL_SORT_BUF : CD_OBJ_SORT_BUF;
			final int resListSlot;
			final int resIntSlot;
			final int resDoubleSlot;
			final int resObjSlot;
			final int hasBestSlot;
			final int bestKeySlot;
			switch (kind) {
				case WHERE -> {
					resListSlot = allocLocal(JvmKind.REF);
					resIntSlot = -1;
					resDoubleSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					if (fuseMapKeys) {
						final IType<?> keyCt = containerExpr.getGamlType() != null
								? containerExpr.getGamlType().getContentType() : null;
						emitLoadConst(cb, keyCt, CD_ITYPE);
						cb.iload(lenSlot);
						cb.invokestatic(CD_RUNTIME, "createTypedList", MTD_CREATE_TYPED_LIST);
					} else {
						cb.aload(objSlot);
						cb.iload(lenSlot);
						cb.invokestatic(CD_RUNTIME, "createWhereList", MTD_CREATE_WHERE_LIST);
					}
					cb.astore(resListSlot);
				}
				case SORT_BY -> {
					resListSlot = allocLocal(JvmKind.REF);
					resIntSlot = -1;
					resDoubleSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					cb.iload(lenSlot);
					cb.invokestatic(CD_RUNTIME,
							sortKeyKind == JvmKind.INT ? "borrowIntSortBuffer"
									: sortKeyKind == JvmKind.DOUBLE ? "borrowDoubleSortBuffer" : "borrowObjSortBuffer",
							sortKeyKind == JvmKind.INT ? MTD_BORROW_INT_SORT
									: sortKeyKind == JvmKind.DOUBLE ? MTD_BORROW_DBL_SORT : MTD_BORROW_OBJ_SORT);
					cb.astore(resListSlot);
				}
				case COLLECT -> {
					resListSlot = allocLocal(JvmKind.REF);
					resIntSlot = -1;
					resDoubleSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					emitLoadConst(cb, bodyExpr.getGamlType(), CD_ITYPE);
					cb.iload(lenSlot);
					cb.invokestatic(CD_RUNTIME, "createTypedList", MTD_CREATE_TYPED_LIST);
					cb.astore(resListSlot);
				}
				case COUNT, ONE_MATCHES -> {
					resListSlot = -1;
					resIntSlot = allocLocal(JvmKind.INT);
					resDoubleSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					cb.iconst_0();
					cb.istore(resIntSlot);
				}
				case ALL_MATCH, NONE_MATCHES -> {
					resListSlot = -1;
					resIntSlot = allocLocal(JvmKind.INT);
					resDoubleSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					cb.iconst_1();
					cb.istore(resIntSlot);
				}
				case FIRST_WITH, LAST_WITH -> {
					resListSlot = -1;
					resIntSlot = -1;
					resDoubleSlot = -1;
					resObjSlot = allocLocal(JvmKind.REF);
					hasBestSlot = -1;
					bestKeySlot = -1;
					cb.aconst_null();
					cb.astore(resObjSlot);
				}
				case SUM_OF -> {
					resListSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					if (numKind == JvmKind.INT) {
						resIntSlot = allocLocal(JvmKind.INT);
						resDoubleSlot = -1;
						cb.iconst_0();
						cb.istore(resIntSlot);
					} else {
						resIntSlot = -1;
						resDoubleSlot = allocLocal(JvmKind.DOUBLE);
						cb.dconst_0();
						cb.dstore(resDoubleSlot);
					}
				}
				case MEAN_OF -> {
					resListSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					resIntSlot = allocLocal(JvmKind.INT);
					resDoubleSlot = allocLocal(JvmKind.DOUBLE);
					cb.iconst_0();
					cb.istore(resIntSlot);
					cb.dconst_0();
					cb.dstore(resDoubleSlot);
				}
				case PRODUCT_OF -> {
					resListSlot = -1;
					resObjSlot = -1;
					hasBestSlot = -1;
					bestKeySlot = -1;
					resIntSlot = allocLocal(JvmKind.INT);
					resDoubleSlot = allocLocal(JvmKind.DOUBLE);
					cb.iconst_0();
					cb.istore(resIntSlot);
					cb.dconst_1();
					cb.dstore(resDoubleSlot);
				}
				case WITH_MAX_OF, WITH_MIN_OF, MAX_OF, MIN_OF -> {
					resListSlot = -1;
					resIntSlot = -1;
					resDoubleSlot = -1;
					resObjSlot = allocLocal(JvmKind.REF);
					hasBestSlot = allocLocal(JvmKind.BOOL);
					bestKeySlot = allocLocal(numKind);
					cb.aconst_null();
					cb.astore(resObjSlot);
					cb.iconst_0();
					cb.istore(hasBestSlot);
					if (numKind == JvmKind.INT) {
						cb.iconst_0();
						cb.istore(bestKeySlot);
					} else {
						cb.dconst_0();
						cb.dstore(bestKeySlot);
					}
				}
				default -> throw new IllegalStateException();
			}

			final int candKeySlot = (kind == IteratorKind.WITH_MAX_OF || kind == IteratorKind.WITH_MIN_OF
					|| kind == IteratorKind.MAX_OF || kind == IteratorKind.MIN_OF) ? allocLocal(numKind) : -1;
			final int containerTypeId =
					containerExpr.getGamlType() == null ? IType.NONE : containerExpr.getGamlType().id();
			final int specializedMode =
					containerTypeId == IType.SPECIES ? 0 : containerTypeId == IType.LIST ? 1 : -1;
			final int elemCtId = (specializedMode == 1 && containerExpr.getGamlType().getContentType() != null)
					? containerExpr.getGamlType().getContentType().id() : IType.NONE;
			final boolean canPrimElem = !syncScopeEach
					&& (elemCtId == IType.INT || elemCtId == IType.FLOAT)
					&& kind != IteratorKind.WHERE && kind != IteratorKind.SORT_BY && kind != IteratorKind.FIRST_WITH
					&& kind != IteratorKind.LAST_WITH
					&& kind != IteratorKind.WITH_MAX_OF && kind != IteratorKind.WITH_MIN_OF;
			final int collectBodyTypeId =
					kind == IteratorKind.COLLECT && bodyExpr.getGamlType() != null ? bodyExpr.getGamlType().id()
							: IType.NONE;
			final JvmKind collectBodyKind = kind == IteratorKind.COLLECT ? inferExprKind(bodyExpr) : JvmKind.REF;
			final boolean collectPrimDouble = kind == IteratorKind.COLLECT && collectBodyTypeId == IType.FLOAT
					&& (collectBodyKind == JvmKind.DOUBLE || collectBodyKind == JvmKind.INT);
			final boolean collectPrimInt =
					kind == IteratorKind.COLLECT && collectBodyTypeId == IType.INT && collectBodyKind == JvmKind.INT;

			final java.util.function.Consumer<CodeBuilder> emitLoop = loopCb -> {
				final Label loopExit = loopCb.newLabel();
				final java.util.function.BiConsumer<Label, EachBinding> emitIterBodyWithBinding = (loopCont,
						binding) -> {
					invalidateSlotCache();
					if (syncScopeEach) {
						loopCb.aload(SCOPE_SLOT);
						loopCb.loadConstant(eachName);
						loopCb.aload(binding.elemSlot);
						loopCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
					}
					eachStack.push(binding);
					try {
						if (filterExpr != null) {
							emitExprAs(loopCb, filterExpr, JvmKind.BOOL);
							loopCb.ifeq(loopCont);
						}
						switch (kind) {
							case WHERE -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.aload(resListSlot);
								loopCb.aload(elemSlot);
								loopCb.invokeinterface(CD_ILIST, "add", MTD_LIST_ADD);
								loopCb.pop();
							}
							case SORT_BY -> {
								loopCb.aload(resListSlot);
								loopCb.aload(elemSlot);
								emitExprAs(loopCb, bodyExpr, sortKeyKind);
								loopCb.invokevirtual(sortBufDesc, "add",
										sortKeyKind == JvmKind.INT ? MTD_INT_SORT_ADD
												: sortKeyKind == JvmKind.DOUBLE ? MTD_DBL_SORT_ADD : MTD_OBJ_SORT_ADD);
							}
							case COLLECT -> {
								loopCb.aload(resListSlot);
								if (collectPrimDouble) {
									emitExprAs(loopCb, bodyExpr, JvmKind.DOUBLE);
									loopCb.invokestatic(CD_RUNTIME, "listAddDouble", MTD_LIST_ADD_DOUBLE);
								} else if (collectPrimInt) {
									emitExprAs(loopCb, bodyExpr, JvmKind.INT);
									loopCb.invokestatic(CD_RUNTIME, "listAddInt", MTD_LIST_ADD_INT);
								} else {
									emitExprAs(loopCb, bodyExpr, JvmKind.REF);
									loopCb.invokeinterface(CD_ILIST, "add", MTD_LIST_ADD);
									loopCb.pop();
								}
							}
							case COUNT -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.iinc(resIntSlot, 1);
							}
							case FIRST_WITH -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.aload(elemSlot);
								loopCb.astore(resObjSlot);
								loopCb.goto_(loopExit);
							}
							case LAST_WITH -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.aload(elemSlot);
								loopCb.astore(resObjSlot);
							}
							case ONE_MATCHES -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.iconst_1();
								loopCb.istore(resIntSlot);
								loopCb.goto_(loopExit);
							}
							case ALL_MATCH -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifne(loopCont);
								loopCb.iconst_0();
								loopCb.istore(resIntSlot);
								loopCb.goto_(loopExit);
							}
							case NONE_MATCHES -> {
								emitExprAs(loopCb, bodyExpr, JvmKind.BOOL);
								loopCb.ifeq(loopCont);
								loopCb.iconst_0();
								loopCb.istore(resIntSlot);
								loopCb.goto_(loopExit);
							}
							case SUM_OF -> {
								if (numKind == JvmKind.INT) {
									loopCb.iload(resIntSlot);
									emitExprAs(loopCb, bodyExpr, JvmKind.INT);
									loopCb.iadd();
									loopCb.istore(resIntSlot);
								} else {
									loopCb.dload(resDoubleSlot);
									emitExprAs(loopCb, bodyExpr, JvmKind.DOUBLE);
									loopCb.dadd();
									loopCb.dstore(resDoubleSlot);
								}
							}
							case MEAN_OF -> {
								loopCb.dload(resDoubleSlot);
								emitExprAs(loopCb, bodyExpr, JvmKind.DOUBLE);
								loopCb.dadd();
								loopCb.dstore(resDoubleSlot);
								loopCb.iinc(resIntSlot, 1);
							}
							case PRODUCT_OF -> {
								loopCb.dload(resDoubleSlot);
								emitExprAs(loopCb, bodyExpr, JvmKind.DOUBLE);
								loopCb.dmul();
								loopCb.dstore(resDoubleSlot);
								loopCb.iinc(resIntSlot, 1);
							}
							case WITH_MAX_OF, WITH_MIN_OF, MAX_OF, MIN_OF -> {
								final boolean isMax = kind == IteratorKind.WITH_MAX_OF || kind == IteratorKind.MAX_OF;
								emitExprAs(loopCb, bodyExpr, numKind);
								if (numKind == JvmKind.INT) {
									loopCb.istore(candKeySlot);
								} else {
									loopCb.dstore(candKeySlot);
								}
								final Label updateBest = loopCb.newLabel();
								loopCb.iload(hasBestSlot);
								loopCb.ifeq(updateBest);
								if (numKind == JvmKind.INT) {
									loopCb.iload(candKeySlot);
									loopCb.iload(bestKeySlot);
									if (isMax) {
										loopCb.if_icmple(loopCont);
									} else {
										loopCb.if_icmpge(loopCont);
									}
								} else {
									// Double.compare(bestKey, candKey) matches ((Comparable) bestKey).compareTo(candKey)
									// including NaN ordering.
									loopCb.dload(bestKeySlot);
									loopCb.dload(candKeySlot);
									loopCb.invokestatic(CD_Double, "compare", MTD_DOUBLE_COMPARE);
									if (isMax) {
										loopCb.ifge(loopCont);
									} else {
										loopCb.ifle(loopCont);
									}
								}
								loopCb.labelBinding(updateBest);
								loopCb.iconst_1();
								loopCb.istore(hasBestSlot);
								if (kind == IteratorKind.WITH_MAX_OF || kind == IteratorKind.WITH_MIN_OF) {
									loopCb.aload(elemSlot);
									loopCb.astore(resObjSlot);
								}
								if (numKind == JvmKind.INT) {
									loopCb.iload(candKeySlot);
									loopCb.istore(bestKeySlot);
								} else {
									loopCb.dload(candKeySlot);
									loopCb.dstore(bestKeySlot);
								}
							}
						}
					} finally {
						eachStack.pop();
						invalidateSlotCache();
					}
				};

				final java.util.function.Consumer<Label> emitIterBody =
						loopCont -> emitIterBodyWithBinding.accept(loopCont,
								new EachBinding(eachName, elemSlot, JvmKind.REF));

				// P4: for statically known SPECIES or LIST containers, emit a tight single-mode loop without
				// per-iteration modeSlot branching; keep the 3-mode loop as a cold fallback for other runtime shapes.
				if (specializedMode == 0) {
					final Label genericLoop = loopCb.newLabel();
					loopCb.iload(modeSlot);
					loopCb.ifne(genericLoop);
					final Label fastHead = loopCb.newLabel();
					final Label fastCont = loopCb.newLabel();
					loopCb.labelBinding(fastHead);
					loopCb.iload(idxSlot);
					loopCb.iload(lenSlot);
					loopCb.if_icmpge(loopExit);
					loopCb.aload(arrSlot);
					loopCb.iload(idxSlot);
					loopCb.aaload();
					loopCb.astore(elemSlot);
					emitIterBody.accept(fastCont);
					loopCb.labelBinding(fastCont);
					loopCb.iinc(idxSlot, 1);
					loopCb.goto_(fastHead);
					loopCb.labelBinding(genericLoop);
				} else if (specializedMode == 1) {
					final Label genericLoop = loopCb.newLabel();
					loopCb.iload(modeSlot);
					loopCb.iconst_1();
					loopCb.if_icmpne(genericLoop);
					// Unboxed primitive GamaFloatList / GamaIntList fast path: reads raw double[] / int[] directly.
					if (canPrimElem) {
						final boolean isIntPrim = elemCtId == IType.INT;
						final int primArrSlot = allocLocal(JvmKind.REF);
						final int primElemSlot = allocLocal(isIntPrim ? JvmKind.INT : JvmKind.DOUBLE);
						final Label notPrimList = loopCb.newLabel();
						loopCb.aload(objSlot);
						loopCb.invokestatic(CD_RUNTIME,
								isIntPrim ? "extractPrimitiveIntArray" : "extractPrimitiveDoubleArray",
								isIntPrim ? MTD_EXTRACT_PRIM_INT_ARR : MTD_EXTRACT_PRIM_DBL_ARR);
						loopCb.dup();
						loopCb.astore(primArrSlot);
						loopCb.ifnull(notPrimList);
						final Label pHead = loopCb.newLabel();
						final Label pCont = loopCb.newLabel();
						loopCb.labelBinding(pHead);
						loopCb.iload(idxSlot);
						loopCb.iload(lenSlot);
						loopCb.if_icmpge(loopExit);
						loopCb.aload(primArrSlot);
						loopCb.iload(idxSlot);
						if (isIntPrim) {
							loopCb.iaload();
							loopCb.istore(primElemSlot);
						} else {
							loopCb.daload();
							loopCb.dstore(primElemSlot);
						}
						emitIterBodyWithBinding.accept(pCont,
								new EachBinding(eachName, primElemSlot, isIntPrim ? JvmKind.INT : JvmKind.DOUBLE));
						loopCb.labelBinding(pCont);
						loopCb.iinc(idxSlot, 1);
						loopCb.goto_(pHead);
						loopCb.labelBinding(notPrimList);
					}
					final Label fastHead = loopCb.newLabel();
					final Label fastCont = loopCb.newLabel();
					loopCb.labelBinding(fastHead);
					loopCb.iload(idxSlot);
					loopCb.iload(lenSlot);
					loopCb.if_icmpge(loopExit);
					loopCb.aload(listSlot);
					loopCb.iload(idxSlot);
					loopCb.invokeinterface(CD_LIST, "get", MTD_LIST_GET);
					loopCb.astore(elemSlot);
					emitIterBody.accept(fastCont);
					loopCb.labelBinding(fastCont);
					loopCb.iinc(idxSlot, 1);
					loopCb.goto_(fastHead);
					loopCb.labelBinding(genericLoop);
				}

				final Label loopHead = loopCb.newLabel();
				final Label loopCont = loopCb.newLabel();
				final Label bodyStart = loopCb.newLabel();
				final Label mode1 = loopCb.newLabel();
				final Label mode2 = loopCb.newLabel();

				loopCb.labelBinding(loopHead);
				loopCb.iload(modeSlot);
				loopCb.ifne(mode1);
				// Mode 0: array
				loopCb.iload(idxSlot);
				loopCb.iload(lenSlot);
				loopCb.if_icmpge(loopExit);
				loopCb.aload(arrSlot);
				loopCb.iload(idxSlot);
				loopCb.aaload();
				loopCb.astore(elemSlot);
				loopCb.goto_(bodyStart);

				// Mode 1: RandomAccess list
				loopCb.labelBinding(mode1);
				loopCb.iload(modeSlot);
				loopCb.iconst_1();
				loopCb.if_icmpne(mode2);
				loopCb.iload(idxSlot);
				loopCb.iload(lenSlot);
				loopCb.if_icmpge(loopExit);
				loopCb.aload(listSlot);
				loopCb.iload(idxSlot);
				loopCb.invokeinterface(CD_LIST, "get", MTD_LIST_GET);
				loopCb.astore(elemSlot);
				loopCb.goto_(bodyStart);

				// Mode 2: Iterator
				loopCb.labelBinding(mode2);
				loopCb.aload(iterSlot);
				loopCb.invokeinterface(CD_ITERATOR, "hasNext", MTD_HAS_NEXT);
				loopCb.ifeq(loopExit);
				loopCb.aload(iterSlot);
				loopCb.invokeinterface(CD_ITERATOR, "next", MTD_NEXT);
				loopCb.astore(elemSlot);

				loopCb.labelBinding(bodyStart);
				emitIterBody.accept(loopCont);

				loopCb.labelBinding(loopCont);
				loopCb.iinc(idxSlot, 1);
				loopCb.goto_(loopHead);

				loopCb.labelBinding(loopExit);
			};

			if (syncScopeEach) {
				final int prevEachSlot = allocLocal(JvmKind.REF);
				final int exSlot = allocLocal(JvmKind.REF);
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(eachName);
				cb.invokeinterface(CD_ISCOPE, "getEach", MTD_SCOPE_GET_EACH);
				cb.astore(prevEachSlot);
				cb.trying(emitLoop::accept, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.loadConstant(eachName);
					handlerCb.aload(prevEachSlot);
					handlerCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
				cb.aload(SCOPE_SLOT);
				cb.loadConstant(eachName);
				cb.aload(prevEachSlot);
				cb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
			} else {
				emitLoop.accept(cb);
			}
			invalidateSlotCache();

			return switch (kind) {
				case WHERE, COLLECT -> {
					cb.aload(resListSlot);
					yield JvmKind.REF;
				}
				case SORT_BY -> {
					cb.aload(resListSlot);
					cb.aload(objSlot);
					final IType<?> fallbackCt = containerExpr.getGamlType() != null
							? containerExpr.getGamlType().getContentType() : null;
					emitLoadConst(cb, fallbackCt, CD_ITYPE);
					cb.invokevirtual(sortBufDesc, "finish", MTD_SORT_FINISH);
					yield JvmKind.REF;
				}
				case COUNT -> {
					cb.iload(resIntSlot);
					yield JvmKind.INT;
				}
				case ONE_MATCHES, ALL_MATCH, NONE_MATCHES -> {
					cb.iload(resIntSlot);
					yield JvmKind.BOOL;
				}
				case FIRST_WITH, LAST_WITH, WITH_MAX_OF, WITH_MIN_OF -> {
					cb.aload(resObjSlot);
					yield JvmKind.REF;
				}
				case MAX_OF, MIN_OF -> {
					final Label emptyLab = cb.newLabel();
					final Label doneLab = cb.newLabel();
					cb.iload(hasBestSlot);
					cb.ifeq(emptyLab);
					if (numKind == JvmKind.INT) {
						cb.iload(bestKeySlot);
						cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
					} else {
						cb.dload(bestKeySlot);
						cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
					}
					cb.goto_(doneLab);
					cb.labelBinding(emptyLab);
					cb.aconst_null();
					cb.labelBinding(doneLab);
					yield JvmKind.REF;
				}
				case SUM_OF -> {
					if (numKind == JvmKind.INT) {
						cb.iload(resIntSlot);
						yield JvmKind.INT;
					}
					cb.dload(resDoubleSlot);
					yield JvmKind.DOUBLE;
				}
				case MEAN_OF -> {
					final Label emptyLab = cb.newLabel();
					final Label doneLab = cb.newLabel();
					cb.iload(resIntSlot);
					cb.ifeq(emptyLab);
					cb.dload(resDoubleSlot);
					cb.iload(resIntSlot);
					cb.i2d();
					cb.ddiv();
					cb.goto_(doneLab);
					cb.labelBinding(emptyLab);
					cb.dconst_0();
					cb.labelBinding(doneLab);
					yield JvmKind.DOUBLE;
				}
				case PRODUCT_OF -> {
					final Label emptyLab = cb.newLabel();
					final Label doneLab = cb.newLabel();
					cb.iload(resIntSlot);
					cb.ifeq(emptyLab);
					cb.dload(resDoubleSlot);
					cb.goto_(doneLab);
					cb.labelBinding(emptyLab);
					cb.dconst_0();
					cb.labelBinding(doneLab);
					yield JvmKind.DOUBLE;
				}
			};
			} finally {
				this.hoistedSimSlot = prevSimSlot;
				unhoistLoopMapKeyHashes(newlyHoistedHashes);
			}
		}

		/**
		 * Emits a Stage 3 direct call for a statically resolved GAML action: inlines small pure self-targeted actions
		 * directly into caller bytecode (skipping {@code MethodHandle.invokeExact}, {@code CompiledAction} allocation,
		 * and boxing while sharing {@code typedSelfSlot}), or dispatches via {@code MethodHandle.invokeExact} with a
		 * monomorphic species guard and zero-double-evaluation polymorphic fallback.
		 */
		private JvmKind tryEmitDirectActionCall(final CodeBuilder cb, final IExpression.ActionCall ac) {
			final ResolvedActionCall rac = resolveDirectActionCall(ac, ownerClass, modelSpecies);
			if (rac == null) return null;

			final boolean isSelfCall = ac.isTargetCurrent();
			final int targetSlot;
			if (isSelfCall) {
				targetSlot = SELF_SLOT;
			} else {
				targetSlot = allocLocal(JvmKind.REF);
				emitExprAs(cb, ac.getTarget(), JvmKind.REF);
				cb.astore(targetSlot);
			}

			// Evaluate call-site supplied arguments ONCE in call-site order (matching ActionCallOperator.getRuntimeArgs)
			// before filling omitted compile-time-constant defaults. Fallbacks receive only supplied arguments so
			// overriding child actions still apply their own defaults for omitted parameters.
			final int n = rac.formalNames().length;
			final LocalSlot[] argSlots = new LocalSlot[n];
			final String[] rawPassedNames = ac.getArgNames();
			final IExpression<?>[] passedExprs = ac.getArgExprs();
			final int passedCount = rawPassedNames == null ? 0 : rawPassedNames.length;
			final String[] suppliedNames = passedCount == 0 ? new String[0] : rawPassedNames;
			final LocalSlot[] suppliedSlots = new LocalSlot[passedCount];
			for (int p = 0; p < passedCount; p++) {
				final String passedName = suppliedNames[p];
				int fi = -1;
				for (int j = 0; j < n; j++) {
					if (rac.formalNames()[j].equals(passedName)) {
						fi = j;
						break;
					}
				}
				final IType<?> formalType = rac.formalTypes()[fi];
				final JvmKind k = JvmKind.ofType(formalType);
				final LocalSlot slot = new LocalSlot(allocLocal(k), k);
				argSlots[fi] = slot;
				suppliedSlots[p] = slot;
				final IExpression<?> argExpr = passedExprs[p];
				emitExprAs(cb, argExpr, k);
				if (k == JvmKind.REF && formalType != null && formalType.id() != IType.NONE
						&& !formalType.equals(argExpr.getGamlType())) {
					final int tmp = allocLocal(JvmKind.REF);
					cb.astore(tmp);
					cb.aload(SCOPE_SLOT);
					emitLoadConst(cb, formalType, CD_ITYPE);
					cb.aload(tmp);
					cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
				}
				storeLocal(cb, slot);
			}
			for (int i = 0; i < n; i++) {
				if (argSlots[i] != null) { continue; }
				final IType<?> formalType = rac.formalTypes()[i];
				final JvmKind k = JvmKind.ofType(formalType);
				final LocalSlot slot = new LocalSlot(allocLocal(k), k);
				argSlots[i] = slot;
				final IExpression<?> defExpr = rac.matchedArgs()[i];
				if (defExpr == null) {
					emitDefaultForLocal(cb, formalType, slot);
				} else {
					emitExprAs(cb, defExpr, k);
					if (k == JvmKind.REF && formalType != null && formalType.id() != IType.NONE
							&& !formalType.equals(defExpr.getGamlType())) {
						final int tmp = allocLocal(JvmKind.REF);
						cb.astore(tmp);
						cb.aload(SCOPE_SLOT);
						emitLoadConst(cb, formalType, CD_ITYPE);
						cb.aload(tmp);
						cb.invokestatic(CD_RUNTIME, "castLocal", MTD_CAST_LOCAL);
					}
					storeLocal(cb, slot);
				}
			}
			invalidateSlotCache();

			if (isSelfCall) {
				final JvmKind inlined = tryInlineSelfActionCall(cb, ac, rac, argSlots, suppliedNames, suppliedSlots);
				if (inlined != null) return inlined;
			} else if (hasSubSpecies(rac.targetSpecies(), modelSpecies)) {
				// Polymorphic remote call target: skip the dead monomorphic canDirectRemoteCall guard and dispatch
				// directly through PolyCache, which caches concrete subspecies in volatile inline-cache slots.
				emitInvokeActionFallback(cb, targetSlot, ac.getActionName(), suppliedNames, suppliedSlots);
				return JvmKind.REF;
			}

			final CompiledAction ca = getOrCompileDirectAction(rac.action(), rac.targetSpecies(), modelSpecies);

			// If direct compilation was skipped (e.g. active recursive cycle), dispatch via fallback with already-
			// evaluated arguments so caller locals still never escape or double-evaluate.
			if (ca == null) {
				emitInvokeActionFallback(cb, targetSlot, ac.getActionName(), suppliedNames, suppliedSlots);
				return JvmKind.REF;
			}

			final JvmKind retKind = ca.returnKind();
			final LocalSlot resSlot = new LocalSlot(allocLocal(retKind), retKind);
			final Label fallbackLabel = cb.newLabel();
			final Label doneLabel = cb.newLabel();

			// A caller may outlive the action body it captured as hidden class data.
			final ClassDesc binding = ClassDesc.of(CompiledAction.class.getName());
			emitLoadConst(cb, ca, binding);
			cb.invokevirtual(binding, "isCurrent", MethodTypeDesc.of(CD_boolean));
			cb.ifeq(fallbackLabel);

			// Monomorphic species guard
			if (isSelfCall) {
				emitCanDirectSelfCall(cb, rac.targetSpecies());
			} else {
				cb.aload(SCOPE_SLOT);
				cb.aload(targetSlot);
				emitLoadConst(cb, rac.targetSpecies(), CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "canDirectRemoteCall", MTD_CAN_DIRECT_REMOTE);
			}
			cb.ifeq(fallbackLabel);

			final MethodTypeDesc invokeMtd = ca.handle().type().describeConstable().orElseThrow();
			if (isSelfCall) {
				emitLoadConst(cb, ca.handle(), CD_METHOD_HANDLE);
				cb.aload(SCOPE_SLOT);
				cb.aload(SELF_SLOT);
				for (int i = 0; i < n; i++) { loadLocal(cb, argSlots[i]); }
				cb.invokevirtual(CD_METHOD_HANDLE, "invokeExact", invokeMtd);
				storeLocal(cb, resSlot);
			} else {
				final int targetObjSlot = allocLocal(JvmKind.REF);
				final int pushedSlot = allocLocal(JvmKind.BOOL);
				final int exSlot = allocLocal(JvmKind.REF);
				cb.aload(targetSlot);
				cb.checkcast(CD_IOBJECT);
				cb.astore(targetObjSlot);
				cb.aload(SCOPE_SLOT);
				cb.aload(targetObjSlot);
				cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_OBJ);
				cb.istore(pushedSlot);
				cb.trying(tryCb -> {
					emitLoadConst(tryCb, ca.handle(), CD_METHOD_HANDLE);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aload(targetObjSlot);
					for (int i = 0; i < n; i++) { loadLocal(tryCb, argSlots[i]); }
					tryCb.invokevirtual(CD_METHOD_HANDLE, "invokeExact", invokeMtd);
					storeLocal(tryCb, resSlot);
					final Label noPop = tryCb.newLabel();
					tryCb.iload(pushedSlot);
					tryCb.ifeq(noPop);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aload(targetObjSlot);
					tryCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					tryCb.labelBinding(noPop);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					final Label noPop = handlerCb.newLabel();
					handlerCb.iload(pushedSlot);
					handlerCb.ifeq(noPop);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aload(targetObjSlot);
					handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					handlerCb.labelBinding(noPop);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
			}
			cb.goto_(doneLabel);

			// Polymorphic / dead / cross-scope fallback path
			cb.labelBinding(fallbackLabel);
			emitInvokeActionFallback(cb, targetSlot, ac.getActionName(), suppliedNames, suppliedSlots);
			convertKind(cb, JvmKind.REF, retKind);
			storeLocal(cb, resSlot);

			cb.labelBinding(doneLabel);
			loadLocal(cb, resSlot);
			return retKind;
		}

		/**
		 * Attempts to inline a small, frame-free self-targeted user action directly into the caller's bytecode,
		 * keeping a monomorphic {@code canDirectSelfCall} guard so sub-species overrides still dispatch cleanly.
		 */
		private JvmKind tryInlineSelfActionCall(final CodeBuilder cb, final IExpression.ActionCall ac,
				final ResolvedActionCall rac, final LocalSlot[] argSlots, final String[] suppliedNames,
				final LocalSlot[] suppliedSlots) {
			final ActionStatement action = rac.action();
			if (outlineClassDesc != null) return null;
			if (action == null || rac.targetSpecies() != ownerClass || ownerClass == null) return null;
			if (inlineDepth >= MAX_INLINE_DEPTH || action == directAction || inliningActions.contains(action))
				return null;
			final IStatement[] calleeCmds = action.getCommands();
			if (calleeCmds == null || calleeCmds.length == 0) return null;
			// Count nested statements recursively (not just top-level length) so large actions wrapped in a single
			// `if (...) { ... }` do not blow the caller past HotSpot's 8,000-byte HugeMethodLimit and lose C2 JIT.
			final int totalStmts = countInlineStatements(calleeCmds, MAX_INLINED_ACTION_STMTS);
			if (totalStmts <= 0 || totalStmts > MAX_INLINED_ACTION_STMTS
					|| inlinedStmtsCount + totalStmts > MAX_CALLER_INLINED_STMTS)
				return null;
			if (calleeContainsUnsupportedInlineControl(calleeCmds, false)) return null;

			final String[] formalNames = rac.formalNames();
			final Map<String, JvmKind> formalParamMap = new LinkedHashMap<>(formalNames.length * 2);
			for (int i = 0; i < formalNames.length; i++) { formalParamMap.put(formalNames[i], argSlots[i].kind); }
			final Analysis calleeAnalysis = BlockAnalyzer.analyze(action, formalParamMap, ownerClass, modelSpecies);
			if (!calleeAnalysis.hasCompilableWork() || calleeAnalysis.needsLocalFrame()
					|| calleeAnalysis.hasFallbackStatement() || !calleeAnalysis.dispatchLocalReads().isEmpty())
				return null;

			final IType<?> returnType = action.getDescription() == null ? null : action.getDescription().getGamlType();
			final JvmKind rawRetKind = JvmKind.ofType(returnType);
			final JvmKind retKind = rawRetKind != JvmKind.REF && endsWithUnconditionalReturn(calleeCmds)
					? rawRetKind : JvmKind.REF;

			final LocalSlot resSlot = new LocalSlot(allocLocal(retKind), retKind);
			final Label fallbackLabel = cb.newLabel();
			final Label doneLabel = cb.newLabel();

			// Monomorphic species guard: guarantees exact action binding & live agent; sub-species fall back cleanly.
			emitCanDirectSelfCall(cb, rac.targetSpecies());
			cb.ifeq(fallbackLabel);

			final Analysis savedAnalysis = this.analysis;
			final Map<String, LocalSlot> savedLocals = new HashMap<>(this.jvmLocals);
			final Set<String> savedParamNames = new HashSet<>(this.paramLocalNames);
			final Deque<LoopContext> savedLoops = new ArrayDeque<>(this.loopStack);
			final Deque<IStatement> savedBranches = new ArrayDeque<>(this.activeBranchFrames);
			final Label savedInlineRetLabel = this.inlineReturnLabel;
			final LocalSlot savedInlineRetSlot = this.inlineReturnSlot;
			final int savedLastResultSlot = this.LAST_RESULT_SLOT;

			inliningActions.add(action);
			inlineDepth++;
			inlinedStmtsCount += totalStmts;
			try {
				this.analysis = calleeAnalysis;
				this.jvmLocals.clear();
				this.paramLocalNames.clear();
				this.loopStack.clear();
				this.activeBranchFrames.clear();
				this.inlineReturnLabel = doneLabel;
				this.inlineReturnSlot = resSlot;

				for (int i = 0; i < formalNames.length; i++) {
					this.jvmLocals.put(formalNames[i], argSlots[i]);
					this.paramLocalNames.add(formalNames[i]);
				}
				for (final Map.Entry<String, JvmKind> entry : calleeAnalysis.localKinds().entrySet()) {
					final String name = entry.getKey();
					if (calleeAnalysis.isJvmLocal(name) && !this.paramLocalNames.contains(name)) {
						final JvmKind kind = entry.getValue();
						final LocalSlot slot = new LocalSlot(allocLocal(kind), kind);
						this.jvmLocals.put(name, slot);
						switch (kind) {
							case INT, BOOL -> {
								cb.iconst_0();
								cb.istore(slot.index);
							}
							case DOUBLE -> {
								cb.dconst_0();
								cb.dstore(slot.index);
							}
							case REF -> {
								cb.aconst_null();
								cb.astore(slot.index);
							}
						}
					}
				}
				final int calleeLastResult = allocLocal(JvmKind.REF);
				cb.aconst_null();
				cb.astore(calleeLastResult);
				this.LAST_RESULT_SLOT = calleeLastResult;

				emitStatements(cb, calleeCmds, true);
				if (retKind == JvmKind.REF) {
					cb.aload(calleeLastResult);
					cb.astore(resSlot.index);
				} else {
					switch (retKind) {
						case INT, BOOL -> {
							cb.iconst_0();
							cb.istore(resSlot.index);
						}
						case DOUBLE -> {
							cb.dconst_0();
							cb.dstore(resSlot.index);
						}
						default -> {}
					}
				}
				cb.goto_(doneLabel);
			} finally {
				inlineDepth--;
				inliningActions.remove(action);
				this.analysis = savedAnalysis;
				this.jvmLocals.clear();
				this.jvmLocals.putAll(savedLocals);
				this.paramLocalNames.clear();
				this.paramLocalNames.addAll(savedParamNames);
				this.loopStack.clear();
				this.loopStack.addAll(savedLoops);
				this.activeBranchFrames.clear();
				this.activeBranchFrames.addAll(savedBranches);
				this.inlineReturnLabel = savedInlineRetLabel;
				this.inlineReturnSlot = savedInlineRetSlot;
				this.LAST_RESULT_SLOT = savedLastResultSlot;
				invalidateSlotCache();
			}

			cb.labelBinding(fallbackLabel);
			emitInvokeActionFallback(cb, SELF_SLOT, ac.getActionName(), suppliedNames, suppliedSlots);
			convertKind(cb, JvmKind.REF, retKind);
			storeLocal(cb, resSlot);

			cb.labelBinding(doneLabel);
			loadLocal(cb, resSlot);
			return retKind;
		}

		private static int countInlineStatements(final IStatement[] commands, final int limit) {
			if (commands == null) return 0;
			int count = 0;
			for (final IStatement s : commands) {
				if (s == null || s.getClass() == ArgStatement.class) { continue; }
				if (++count > limit) return count;
				final String kw = s.getKeyword();
				if (IKeyword.IF.equals(kw) && s instanceof AbstractStatementSequence seq) {
					count += countInlineStatements(seq.getCommands(), limit - count);
					if (count > limit) return count;
					final IStatement alt = BlockAnalyzer.findElseBranch(seq);
					if (alt instanceof AbstractStatementSequence altSeq) {
						count += countInlineStatements(altSeq.getCommands(), limit - count);
						if (count > limit) return count;
					}
				} else if (IKeyword.LOOP.equals(kw) && s instanceof AbstractStatementSequence seq) {
					count += countInlineStatements(seq.getCommands(), limit - count);
					if (count > limit) return count;
				} else if (IKeyword.SWITCH.equals(kw) && s instanceof IStatement.Switch sw) {
					final IStatement[] ms = sw.getMatchStatements();
					if (ms != null) {
						for (final IStatement m : ms) {
							if (m instanceof AbstractStatementSequence mSeq) {
								count += countInlineStatements(mSeq.getCommands(), limit - count);
								if (count > limit) return count;
							}
						}
					}
					final IStatement def = sw.getDefaultStatement();
					if (def instanceof AbstractStatementSequence defSeq) {
						count += countInlineStatements(defSeq.getCommands(), limit - count);
						if (count > limit) return count;
					}
				} else if (s instanceof AbstractStatementSequence seq) {
					count += countInlineStatements(seq.getCommands(), limit - count);
					if (count > limit) return count;
				}
			}
			return count;
		}

		private static boolean calleeContainsUnsupportedInlineControl(final IStatement[] commands,
				final boolean inLoop) {
			if (commands == null) return false;
			for (final IStatement s : commands) {
				if (s == null || s.getClass() == ArgStatement.class) { continue; }
				final String kw = s.getKeyword();
				if (kw == null) return true;
				switch (kw) {
					case IKeyword.TRY, "die", IKeyword.ASK, IKeyword.CREATE, IKeyword.DRAW, IKeyword.WRITE -> {
						return true;
					}
					case IKeyword.BREAK, IKeyword.CONTINUE -> {
						if (!inLoop) return true;
					}
					case IKeyword.IF -> {
						if (s instanceof AbstractStatementSequence seq) {
							if (calleeContainsUnsupportedInlineControl(seq.getCommands(), inLoop)) return true;
							final IStatement alt = BlockAnalyzer.findElseBranch(seq);
							if (alt instanceof AbstractStatementSequence altSeq
									&& calleeContainsUnsupportedInlineControl(altSeq.getCommands(), inLoop))
								return true;
						}
					}
					case IKeyword.LOOP -> {
						if (s instanceof AbstractStatementSequence seq
								&& calleeContainsUnsupportedInlineControl(seq.getCommands(), true))
							return true;
					}
					case IKeyword.SWITCH -> {
						if (s instanceof IStatement.Switch sw) {
							final IStatement[] ms = sw.getMatchStatements();
							if (ms != null) {
								for (final IStatement m : ms) {
									if (m instanceof AbstractStatementSequence mSeq
											&& calleeContainsUnsupportedInlineControl(mSeq.getCommands(), inLoop))
										return true;
								}
							}
							final IStatement def = sw.getDefaultStatement();
							if (def instanceof AbstractStatementSequence defSeq
									&& calleeContainsUnsupportedInlineControl(defSeq.getCommands(), inLoop))
								return true;
						}
					}
					default -> {}
				}
			}
			return false;
		}

		/**
		 * Emits a Stage 5D direct invocation of a Java {@link PrimitiveStatement} (e.g. {@code do wander},
		 * {@code do goto}, {@code do move}, {@code do die}) evaluating target and arguments once in bytecode so
		 * caller locals never escape and {@code DoStatement}/{@code ActionCallOperator}/{@code Arguments}/
		 * {@code Invocation} allocations are skipped.
		 */
		private JvmKind tryEmitPrimitiveActionCall(final CodeBuilder cb, final IExpression.ActionCall ac) {
			final ResolvedPrimitiveCall rpc = resolvePrimitiveActionCall(ac, ownerClass, modelSpecies);
			if (rpc == null) return null;

			final boolean isSelfCall = ac.isTargetCurrent();
			final int targetSlot;
			if (isSelfCall) {
				targetSlot = SELF_SLOT;
			} else {
				targetSlot = allocLocal(JvmKind.REF);
				emitExprAs(cb, ac.getTarget(), JvmKind.REF);
				cb.astore(targetSlot);
			}

			final int n = rpc.argExprs() == null ? 0 : rpc.argExprs().length;
			final PrimitiveStatement prim = rpc.prim();
			final int[] formalIndexMap = prim.hasDeducedSignature() ? prim.buildFormalIndexMap(rpc.argNames()) : null;
			if (formalIndexMap != null) {
				final int formalCount = prim.getFormalArgCount();
				if (formalCount > 0 && formalCount <= MAX_DIRECT_ACTION_ARGS) {
					final JvmKind directKind = tryEmitDirectJavaActionCall(cb, rpc, prim, isSelfCall, targetSlot,
							formalIndexMap, formalCount);
					if (directKind != null) return directKind;
				}

				// Signature-deduced primitive fallback: evaluate arguments left-to-right straight into formal-order
				// Object[] so BytecodeRuntime skips scope.push(prim), addVarWithValue, and valuesInFormalOrder.
				final int argArrSlot;
				if (formalCount > 0) {
					argArrSlot = allocLocal(JvmKind.REF);
					cb.loadConstant(formalCount);
					cb.anewarray(CD_Object);
					cb.astore(argArrSlot);
					for (int i = 0; i < n; i++) {
						cb.aload(argArrSlot);
						cb.loadConstant(formalIndexMap[i]);
						emitExprAs(cb, rpc.argExprs()[i], JvmKind.REF);
						cb.aastore();
					}
				} else {
					argArrSlot = -1;
				}

				cb.aload(SCOPE_SLOT);
				cb.aload(targetSlot);
				emitLoadConst(cb, rpc.targetSpecies(), CD_ICLASS);
				emitLoadConst(cb, prim, CD_PRIM_STMT);
				cb.loadConstant(rpc.actionName());
				if (n > 0) {
					emitLoadConst(cb, rpc.argNames(), CD_STRING_ARRAY);
					emitLoadConst(cb, formalIndexMap, CD_INT_ARRAY);
				} else {
					cb.aconst_null();
					cb.aconst_null();
				}
				if (formalCount > 0) {
					cb.aload(argArrSlot);
				} else {
					cb.aconst_null();
				}
				if (isSelfCall) {
					cb.invokestatic(CD_RUNTIME, "invokeTypedPrimitiveSelf", MTD_INVOKE_TYPED_PRIM_SELF);
				} else {
					cb.invokestatic(CD_RUNTIME, "invokeTypedPrimitiveRemote", MTD_INVOKE_TYPED_PRIM_REMOTE);
				}
				invalidateSlotCache();
				return JvmKind.REF;
			}

			final int argArrSlot;
			if (n > 0) {
				argArrSlot = allocLocal(JvmKind.REF);
				cb.loadConstant(n);
				cb.anewarray(CD_Object);
				cb.astore(argArrSlot);
				for (int i = 0; i < n; i++) {
					cb.aload(argArrSlot);
					cb.loadConstant(i);
					emitExprAs(cb, rpc.argExprs()[i], JvmKind.REF);
					cb.aastore();
				}
			} else {
				argArrSlot = -1;
			}

			cb.aload(SCOPE_SLOT);
			cb.aload(targetSlot);
			emitLoadConst(cb, rpc.targetSpecies(), CD_ICLASS);
			emitLoadConst(cb, prim, CD_PRIM_STMT);
			cb.loadConstant(rpc.actionName());
			if (n > 0) {
				emitLoadConst(cb, rpc.argNames(), CD_STRING_ARRAY);
				cb.aload(argArrSlot);
			} else {
				cb.aconst_null();
				cb.aconst_null();
			}
			if (isSelfCall) {
				cb.invokestatic(CD_RUNTIME, "invokePrimitiveSelf", MTD_INVOKE_PRIM_SELF);
			} else {
				cb.invokestatic(CD_RUNTIME, "invokePrimitiveRemote", MTD_INVOKE_PRIM_REMOTE);
			}
			invalidateSlotCache();
			return JvmKind.REF;
		}

		/**
		 * P0 Step 3: Links a signature-deduced primitive {@code @action} method directly via {@link JavaActionLinker}
		 * and invokes it with {@code MethodHandle.invokeExact}, eliminating {@code Object[]} allocation, primitive
		 * boxing, and scope frame pushes on the monomorphic fast path.
		 */
		private JvmKind tryEmitDirectJavaActionCall(final CodeBuilder cb, final ResolvedPrimitiveCall rpc,
				final PrimitiveStatement prim, final boolean isSelfCall, final int targetSlot,
				final int[] formalIndexMap, final int formalCount) {
			final Method method = prim.getJavaMethod();
			if (method == null) return null;
			final Object skill = prim.getSkill();
			// Skill primitives whose skill instance is not yet bound via setEnclosing stay on invokeTypedPrimitive*.
			if (skill == null && gama.api.kernel.skill.ISkill.class.isAssignableFrom(method.getDeclaringClass()))
				return null;
			final int n = rpc.argExprs() == null ? 0 : rpc.argExprs().length;

			// Determine physical JVM input kinds for each formal parameter (default REF for omitted optional args).
			final IExpression<?>[] formalExprs = new IExpression<?>[formalCount];
			for (int i = 0; i < n; i++) {
				formalExprs[formalIndexMap[i]] = rpc.argExprs()[i];
			}
			final Class<?>[] inputs = new Class<?>[formalCount];
			final JvmKind[] formalKinds = new JvmKind[formalCount];
			for (int f = 0; f < formalCount; f++) {
				final IExpression<?> expr = formalExprs[f];
				JvmKind kind = JvmKind.REF;
				if (expr != null && isGuaranteedNonNull(expr)) {
					kind = inferExprKind(expr);
				}
				formalKinds[f] = kind;
				inputs[f] = switch (kind) {
					case INT -> int.class;
					case DOUBLE -> double.class;
					case BOOL -> boolean.class;
					case REF -> Object.class;
				};
			}

			final MethodHandle mh = JavaActionLinker.link(method, inputs, prim.getOptionalArgFlags());
			if (mh == null) return null;

			// Evaluate passed arguments strictly left-to-right in call-site order into formal-order local slots.
			final LocalSlot[] formalSlots = new LocalSlot[formalCount];
			for (int f = 0; f < formalCount; f++) {
				formalSlots[f] = new LocalSlot(allocLocal(formalKinds[f]), formalKinds[f]);
			}
			final boolean[] supplied = new boolean[formalCount];
			for (int i = 0; i < n; i++) {
				final int fi = formalIndexMap[i];
				supplied[fi] = true;
				emitExprAs(cb, rpc.argExprs()[i], formalKinds[fi]);
				storeLocal(cb, formalSlots[fi]);
			}
			for (int f = 0; f < formalCount; f++) {
				if (!supplied[f]) {
					cb.aconst_null();
					cb.astore(formalSlots[f].index);
				}
			}
			invalidateSlotCache();

			final Class<?> retClass = mh.type().returnType();
			final JvmKind retKind = retClass == int.class ? JvmKind.INT
					: retClass == double.class ? JvmKind.DOUBLE
					: retClass == boolean.class ? JvmKind.BOOL : JvmKind.REF;
			final LocalSlot resSlot = new LocalSlot(allocLocal(retKind), retKind);
			final MethodTypeDesc invokeMtd = mh.type().describeConstable().orElseThrow();
			final Label fallbackLabel = cb.newLabel();
			final Label doneLabel = cb.newLabel();

			// Monomorphic species guard
			if (isSelfCall) {
				emitCanDirectSelfCall(cb, rpc.targetSpecies());
			} else {
				cb.aload(SCOPE_SLOT);
				cb.aload(targetSlot);
				emitLoadConst(cb, rpc.targetSpecies(), CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "canDirectRemoteCall", MTD_CAN_DIRECT_REMOTE);
			}
			cb.ifeq(fallbackLabel);

			final int exSlot = allocLocal(JvmKind.REF);
			if (isSelfCall) {
				cb.aload(SCOPE_SLOT);
				emitLoadConst(cb, prim, CD_ISYM);
				cb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
				cb.trying(tryCb -> {
					emitLoadConst(tryCb, mh, CD_METHOD_HANDLE);
					tryCb.aload(SCOPE_SLOT);
					if (skill != null) {
						emitLoadConst(tryCb, skill, CD_Object);
					} else {
						tryCb.aload(SELF_SLOT);
					}
					for (int f = 0; f < formalCount; f++) { loadLocal(tryCb, formalSlots[f]); }
					tryCb.invokevirtual(CD_METHOD_HANDLE, "invokeExact", invokeMtd);
					storeLocal(tryCb, resSlot);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aconst_null();
					tryCb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aconst_null();
					handlerCb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
			} else {
				final int targetObjSlot = allocLocal(JvmKind.REF);
				final int pushedSlot = allocLocal(JvmKind.BOOL);
				cb.aload(targetSlot);
				cb.checkcast(CD_IOBJECT);
				cb.astore(targetObjSlot);
				cb.aload(SCOPE_SLOT);
				cb.aload(targetObjSlot);
				cb.invokeinterface(CD_ISCOPE, "push", MTD_SCOPE_PUSH_OBJ);
				cb.istore(pushedSlot);
				cb.trying(tryCb -> {
					tryCb.aload(SCOPE_SLOT);
					emitLoadConst(tryCb, prim, CD_ISYM);
					tryCb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
					emitLoadConst(tryCb, mh, CD_METHOD_HANDLE);
					tryCb.aload(SCOPE_SLOT);
					if (skill != null) {
						emitLoadConst(tryCb, skill, CD_Object);
					} else {
						tryCb.aload(targetObjSlot);
					}
					for (int f = 0; f < formalCount; f++) { loadLocal(tryCb, formalSlots[f]); }
					tryCb.invokevirtual(CD_METHOD_HANDLE, "invokeExact", invokeMtd);
					storeLocal(tryCb, resSlot);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aconst_null();
					tryCb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
					final Label noPop = tryCb.newLabel();
					tryCb.iload(pushedSlot);
					tryCb.ifeq(noPop);
					tryCb.aload(SCOPE_SLOT);
					tryCb.aload(targetObjSlot);
					tryCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					tryCb.labelBinding(noPop);
				}, catchCb -> catchCb.catchingAll(handlerCb -> {
					handlerCb.astore(exSlot);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aconst_null();
					handlerCb.invokeinterface(CD_ISCOPE, "setCurrentSymbol", MethodTypeDesc.of(CD_void, CD_ISYM));
					final Label noPop = handlerCb.newLabel();
					handlerCb.iload(pushedSlot);
					handlerCb.ifeq(noPop);
					handlerCb.aload(SCOPE_SLOT);
					handlerCb.aload(targetObjSlot);
					handlerCb.invokeinterface(CD_ISCOPE, "pop", MTD_SCOPE_POP_OBJ);
					handlerCb.labelBinding(noPop);
					handlerCb.aload(exSlot);
					handlerCb.athrow();
				}));
			}
			cb.goto_(doneLabel);

			// Cold polymorphic fallback: box already-evaluated formal slots into call-site order Object[].
			cb.labelBinding(fallbackLabel);
			final LocalSlot[] callSlots = new LocalSlot[n];
			for (int i = 0; i < n; i++) { callSlots[i] = formalSlots[formalIndexMap[i]]; }
			emitInvokeActionFallback(cb, targetSlot, rpc.actionName(), rpc.argNames(), callSlots);
			convertKind(cb, JvmKind.REF, retKind);
			storeLocal(cb, resSlot);

			cb.labelBinding(doneLabel);
			loadLocal(cb, resSlot);
			return retKind;
		}

		private void emitInvokeActionFallback(final CodeBuilder cb, final int targetSlot, final String actionName,
				final String[] formalNames, final LocalSlot[] argSlots) {
			final int n = argSlots.length;
			final CompiledAction.PolyCache cache = new CompiledAction.PolyCache(actionName, n == 0 ? null : formalNames);
			emitLoadConst(cb, cache, CD_POLY_CACHE);
			cb.aload(SCOPE_SLOT);
			cb.aload(targetSlot);
			if (n == 0) {
				cb.invokevirtual(CD_POLY_CACHE, "invoke0", MTD_POLY_0);
			} else if (n == 1) {
				loadLocal(cb, argSlots[0]);
				convertKind(cb, argSlots[0].kind, JvmKind.REF);
				cb.invokevirtual(CD_POLY_CACHE, "invoke1", MTD_POLY_1);
			} else if (n == 2) {
				loadLocal(cb, argSlots[0]);
				convertKind(cb, argSlots[0].kind, JvmKind.REF);
				loadLocal(cb, argSlots[1]);
				convertKind(cb, argSlots[1].kind, JvmKind.REF);
				cb.invokevirtual(CD_POLY_CACHE, "invoke2", MTD_POLY_2);
			} else {
				cb.loadConstant(n);
				cb.anewarray(CD_Object);
				for (int i = 0; i < n; i++) {
					cb.dup();
					cb.loadConstant(i);
					loadLocal(cb, argSlots[i]);
					convertKind(cb, argSlots[i].kind, JvmKind.REF);
					cb.aastore();
				}
				cb.invokevirtual(CD_POLY_CACHE, "invokeN", MTD_POLY_N);
			}
		}

		private JvmKind emitDirectBuiltinRead(final CodeBuilder cb, final byte kind, final IExpression<?> fallback) {
			cb.aload(SCOPE_SLOT);
			cb.aload(SELF_SLOT);
			emitLoadConst(cb, fallback, CD_IEXPR);
			return switch (kind) {
				case AttributeDeclaration.DIRECT_LOCATION -> {
					cb.invokestatic(CD_RUNTIME, "readLocation", MTD_BUILTIN_OBJ);
					yield JvmKind.REF;
				}
				case AttributeDeclaration.DIRECT_SHAPE -> {
					cb.invokestatic(CD_RUNTIME, "readShape", MTD_BUILTIN_OBJ);
					yield JvmKind.REF;
				}
				case AttributeDeclaration.DIRECT_INDEX -> {
					cb.invokestatic(CD_RUNTIME, "readIndex", MTD_BUILTIN_INT);
					yield JvmKind.INT;
				}
				case AttributeDeclaration.DIRECT_NAME -> {
					cb.invokestatic(CD_RUNTIME, "readName", MTD_BUILTIN_OBJ);
					yield JvmKind.REF;
				}
				case AttributeDeclaration.DIRECT_HOST -> {
					cb.invokestatic(CD_RUNTIME, "readHost", MTD_BUILTIN_OBJ);
					yield JvmKind.REF;
				}
				default -> {
					cb.pop();
					cb.pop();
					cb.pop();
					yield emitFallbackExpr(cb, fallback);
				}
			};
		}

		private JvmKind emitSlottedAgentRead(final CodeBuilder cb, final IClass cls, final byte sk, final int idx,
				final int bit, final IExpression<?> fallback) {
			if (soaActive && cls == ownerClass && soaColSlot(sk, idx) >= 0) {
				final int colSlot = soaColSlot(sk, idx);
				final Label fastRead = cb.newLabel();
				final Label uninit = cb.newLabel();
				final Label done = cb.newLabel();
				if (bit >= 0 && bit < 64 && soaInitMask0Slot >= 0) {
					if (soaAllInitSlot >= 0) {
						cb.iload(soaAllInitSlot);
						cb.ifne(fastRead);
					}
					cb.aload(soaInitMask0Slot);
					cb.iload(soaIdxSlot);
					cb.laload();
					cb.loadConstant(1L << bit);
					cb.land();
					cb.lconst_0();
					cb.lcmp();
					cb.ifeq(uninit);
				} else {
					cb.aload(soaStorageSlot);
					cb.iload(soaIdxSlot);
					cb.loadConstant(bit);
					cb.invokeinterface(CD_IGRID_SOA, "isSlotInitialized", MTD_SOA_IS_INIT);
					cb.ifeq(uninit);
				}
				cb.labelBinding(fastRead);
				cb.aload(colSlot);
				cb.iload(soaIdxSlot);
				switch (sk) {
					case AttributeLayout.SLOT_INT -> cb.iaload();
					case AttributeLayout.SLOT_DOUBLE -> cb.daload();
					case AttributeLayout.SLOT_BOOL -> cb.baload();
					default -> cb.aaload();
				}
				cb.goto_(done);
				cb.labelBinding(uninit);
				cb.aload(SCOPE_SLOT);
				cb.aload(soaAgentsSlot);
				cb.iload(soaIdxSlot);
				emitLoadConst(cb, fallback, CD_IEXPR);
				cb.invokestatic(CD_RUNTIME, "readSoaFallback", MTD_READ_SOA_FB);
				switch (sk) {
					case AttributeLayout.SLOT_INT -> unboxToKind(cb, JvmKind.INT);
					case AttributeLayout.SLOT_DOUBLE -> unboxToKind(cb, JvmKind.DOUBLE);
					case AttributeLayout.SLOT_BOOL -> unboxToKind(cb, JvmKind.BOOL);
					default -> {}
				}
				cb.labelBinding(done);
				return switch (sk) {
					case AttributeLayout.SLOT_INT -> JvmKind.INT;
					case AttributeLayout.SLOT_DOUBLE -> JvmKind.DOUBLE;
					case AttributeLayout.SLOT_BOOL -> JvmKind.BOOL;
					default -> JvmKind.REF;
				};
			}
			final boolean canCache = !soaActive && cls == ownerClass;
			final long cacheKey = canCache ? selfSlotKey(sk, idx) : 0L;
			if (canCache) {
				final LocalSlot cached = bbSlotCache.get(cacheKey);
				if (cached != null) {
					loadLocal(cb, cached);
					return cached.kind;
				}
			}
			if (resolveInlineSlot(cls, sk, idx, bit) != null) {
				// Direct getfield on hoisted typedSelfSlot: skips BytecodeRuntime.read*Slot, species check & tableswitch!
				final Label uninit = cb.newLabel();
				final Label done = cb.newLabel();
				cb.aload(typedSelfSlot);
				cb.loadConstant(bit);
				cb.invokevirtual(inlineAgentBase, "isSlotInitialized", MethodTypeDesc.of(CD_boolean, CD_int));
				cb.ifeq(uninit);
				cb.aload(typedSelfSlot);
				cb.getfield(inlineAgentClass, fieldPrefixFor(sk) + idx, fieldDescFor(sk));
				cb.goto_(done);
				cb.labelBinding(uninit);
				emitLoadConst(cb, fallback, CD_IEXPR);
				cb.aload(SCOPE_SLOT);
				cb.invokeinterface(CD_IEXPR, "evaluateInterpreted", MTD_EXPR_VALUE);
				switch (sk) {
					case AttributeLayout.SLOT_INT -> unboxToKind(cb, JvmKind.INT);
					case AttributeLayout.SLOT_DOUBLE -> unboxToKind(cb, JvmKind.DOUBLE);
					case AttributeLayout.SLOT_BOOL -> unboxToKind(cb, JvmKind.BOOL);
					default -> {}
				}
				cb.labelBinding(done);
				final JvmKind kind = switch (sk) {
					case AttributeLayout.SLOT_INT -> JvmKind.INT;
					case AttributeLayout.SLOT_DOUBLE -> JvmKind.DOUBLE;
					case AttributeLayout.SLOT_BOOL -> JvmKind.BOOL;
					default -> JvmKind.REF;
				};
				return canCache ? cacheSlotValue(cb, cacheKey, kind) : kind;
			}
			if ((selfKnownMinimalAgent || selfMinimalAgentSlot >= 0) && cls == ownerClass) {
				// SELF_SLOT (or hoisted selfMinimalAgentSlot) is verified as a MinimalAgent of exact species
				// ownerClass: emit direct virtual slot read (devirtualizable per site by C2) without getSpecies().
				final int maReg = selfKnownMinimalAgent ? SELF_SLOT : selfMinimalAgentSlot;
				final Label uninit = cb.newLabel();
				final Label done = cb.newLabel();
				if (!selfKnownMinimalAgent) {
					cb.aload(maReg);
					cb.ifnull(uninit);
				}
				cb.aload(maReg);
				cb.loadConstant(bit);
				cb.invokevirtual(CD_MINIMAL_AGENT, "isSlotInitialized", MTD_MA_IS_SLOT_INIT);
				cb.ifeq(uninit);
				cb.aload(maReg);
				cb.loadConstant(idx);
				final JvmKind kind = switch (sk) {
					case AttributeLayout.SLOT_INT -> {
						cb.invokevirtual(CD_MINIMAL_AGENT, "getIntSlot", MTD_MA_GET_INT_SLOT);
						yield JvmKind.INT;
					}
					case AttributeLayout.SLOT_DOUBLE -> {
						cb.invokevirtual(CD_MINIMAL_AGENT, "getDoubleSlot", MTD_MA_GET_DOUBLE_SLOT);
						yield JvmKind.DOUBLE;
					}
					case AttributeLayout.SLOT_BOOL -> {
						cb.invokevirtual(CD_MINIMAL_AGENT, "getBoolSlot", MTD_MA_GET_BOOL_SLOT);
						yield JvmKind.BOOL;
					}
					default -> {
						cb.invokevirtual(CD_MINIMAL_AGENT, "getObjSlot", MTD_MA_GET_OBJ_SLOT);
						yield JvmKind.REF;
					}
				};
				cb.goto_(done);
				cb.labelBinding(uninit);
				cb.aload(SCOPE_SLOT);
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, cls, CD_ICLASS);
				cb.loadConstant(idx);
				cb.loadConstant(bit);
				emitLoadConst(cb, fallback, CD_IEXPR);
				switch (sk) {
					case AttributeLayout.SLOT_INT -> cb.invokestatic(CD_RUNTIME, "readIntSlot", MTD_READ_INT_SLOT);
					case AttributeLayout.SLOT_DOUBLE -> cb.invokestatic(CD_RUNTIME, "readDoubleSlot",
							MTD_READ_DOUBLE_SLOT);
					case AttributeLayout.SLOT_BOOL -> cb.invokestatic(CD_RUNTIME, "readBoolSlot", MTD_READ_BOOL_SLOT);
					default -> cb.invokestatic(CD_RUNTIME, "readObjSlot", MTD_READ_OBJ_SLOT);
				}
				cb.labelBinding(done);
				return canCache ? cacheSlotValue(cb, cacheKey, kind) : kind;
			}
			cb.aload(SCOPE_SLOT);
			cb.aload(SELF_SLOT);
			emitLoadConst(cb, cls, CD_ICLASS);
			cb.loadConstant(idx);
			cb.loadConstant(bit);
			emitLoadConst(cb, fallback, CD_IEXPR);
			final JvmKind kind = switch (sk) {
				case AttributeLayout.SLOT_INT -> {
					cb.invokestatic(CD_RUNTIME, "readIntSlot", MTD_READ_INT_SLOT);
					yield JvmKind.INT;
				}
				case AttributeLayout.SLOT_DOUBLE -> {
					cb.invokestatic(CD_RUNTIME, "readDoubleSlot", MTD_READ_DOUBLE_SLOT);
					yield JvmKind.DOUBLE;
				}
				case AttributeLayout.SLOT_BOOL -> {
					cb.invokestatic(CD_RUNTIME, "readBoolSlot", MTD_READ_BOOL_SLOT);
					yield JvmKind.BOOL;
				}
				default -> {
					cb.invokestatic(CD_RUNTIME, "readObjSlot", MTD_READ_OBJ_SLOT);
					yield JvmKind.REF;
				}
			};
			return canCache ? cacheSlotValue(cb, cacheKey, kind) : kind;
		}

		private void emitCanDirectSelfCall(final CodeBuilder cb, final IClass expectedSpecies) {
			if (expectedSpecies == ownerClass && typedSelfSlot >= 0) {
				cb.aload(typedSelfSlot);
				cb.invokevirtual(inlineAgentBase, "dead", MTD_AGENT_DEAD);
				cb.iconst_1();
				cb.ixor();
			} else if (expectedSpecies == ownerClass && selfMinimalAgentSlot >= 0) {
				cb.aload(selfMinimalAgentSlot);
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, expectedSpecies, CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "canDirectSelfCallFast", MTD_CAN_DIRECT_SELF_FAST);
			} else {
				cb.aload(SELF_SLOT);
				emitLoadConst(cb, expectedSpecies, CD_ICLASS);
				cb.invokestatic(CD_RUNTIME, "canDirectSelfCall", MTD_CAN_DIRECT_SELF);
			}
		}

		/** Direct built-in simulation clock readers ({@code current_date}, {@code cycle}, {@code step}, {@code time}). */
		private JvmKind tryEmitGlobalClockRead(final CodeBuilder cb, final String name, final IVariable ivar,
				final IExpression<?> fallback) {
			if (!isBuiltinSimClockName(name) || !(ivar instanceof AttributeDeclaration ad) || ad.isFunction()
					|| ad.getter == null)
				return null;
			exprUsesScopeAgent = true;
			cb.aload(SCOPE_SLOT);
			if (hoistedSimSlot >= 0) {
				cb.aload(hoistedSimSlot);
			} else {
				cb.aconst_null();
			}
			emitLoadConst(cb, modelSpecies, CD_ICLASS);
			emitLoadConst(cb, fallback, CD_IEXPR);
			if (ISimulationAgent.CURRENT_DATE.equals(name)) {
				cb.invokestatic(CD_RUNTIME, "readSimCurrentDate", MTD_READ_SIM_CLOCK_OBJ);
				return JvmKind.REF;
			}
			if (IKeyword.CYCLE.equals(name)) {
				cb.invokestatic(CD_RUNTIME, "readSimCycle", MTD_READ_SIM_CLOCK_INT);
				return JvmKind.INT;
			}
			if (IKeyword.STEP.equals(name)) {
				cb.invokestatic(CD_RUNTIME, "readSimStep", MTD_READ_SIM_CLOCK_DOUBLE);
				return JvmKind.DOUBLE;
			}
			cb.invokestatic(CD_RUNTIME, "readSimTime", MTD_READ_SIM_CLOCK_DOUBLE);
			return JvmKind.DOUBLE;
		}

		/** Direct unboxed reader for global {@code function:} ({@code ->}) attributes (e.g. {@code total_co2_emission}). */
		private JvmKind emitGlobalFunctionRead(final CodeBuilder cb, final AttributeDeclaration ad,
				final IExpression<?> fallback, final JvmKind preferred) {
			exprUsesScopeAgent = true;
			invalidateSlotCache();
			final int retTypeId = ad.getType() != null ? ad.getType().id() : IType.NONE;
			final boolean fnNonNull = isGuaranteedNonNull(ad.getFunctionExpression());
			cb.aload(SCOPE_SLOT);
			if (hoistedSimSlot >= 0) {
				cb.aload(hoistedSimSlot);
			} else {
				cb.aconst_null();
			}
			emitLoadConst(cb, modelSpecies, CD_ICLASS);
			emitLoadConst(cb, ad, CD_ATTR_DECL);
			emitLoadConst(cb, fallback, CD_IEXPR);
			if (retTypeId == IType.FLOAT && (preferred == JvmKind.DOUBLE || fnNonNull)) {
				cb.invokestatic(CD_RUNTIME, "readSimDoubleVar", MTD_READ_SIM_DOUBLE_VAR);
				return JvmKind.DOUBLE;
			}
			if (retTypeId == IType.INT && (preferred == JvmKind.INT || fnNonNull)) {
				cb.invokestatic(CD_RUNTIME, "readSimIntVar", MTD_READ_SIM_INT_VAR);
				return JvmKind.INT;
			}
			if (retTypeId == IType.BOOL && (preferred == JvmKind.BOOL || fnNonNull)) {
				cb.invokestatic(CD_RUNTIME, "readSimBoolVar", MTD_READ_SIM_BOOL_VAR);
				return JvmKind.BOOL;
			}
			cb.invokestatic(CD_RUNTIME, "readSimVar", MTD_READ_SIM_VAR);
			return JvmKind.REF;
		}

		private JvmKind emitSlottedGlobalRead(final CodeBuilder cb, final IClass cls, final byte sk, final int idx,
				final int bit, final IExpression<?> fallback) {
			exprUsesScopeAgent = true;
			final boolean canCache = !soaActive && cls == modelSpecies;
			final long cacheKey = canCache ? globalSlotKey(sk, idx) : 0L;
			if (canCache) {
				final LocalSlot cached = bbSlotCache.get(cacheKey);
				if (cached != null) {
					loadLocal(cb, cached);
					return cached.kind;
				}
			}
			cb.aload(SCOPE_SLOT);
			if (hoistedSimSlot >= 0) {
				cb.aload(hoistedSimSlot);
				emitLoadConst(cb, cls, CD_ICLASS);
				cb.loadConstant(idx);
				cb.loadConstant(bit);
				emitLoadConst(cb, fallback, CD_IEXPR);
				final JvmKind kind = switch (sk) {
					case AttributeLayout.SLOT_INT -> {
						cb.invokestatic(CD_RUNTIME, "readSimInt", MTD_READ_SIM_INT);
						yield JvmKind.INT;
					}
					case AttributeLayout.SLOT_DOUBLE -> {
						cb.invokestatic(CD_RUNTIME, "readSimDouble", MTD_READ_SIM_DOUBLE);
						yield JvmKind.DOUBLE;
					}
					case AttributeLayout.SLOT_BOOL -> {
						cb.invokestatic(CD_RUNTIME, "readSimBool", MTD_READ_SIM_BOOL);
						yield JvmKind.BOOL;
					}
					default -> {
						cb.invokestatic(CD_RUNTIME, "readSimObj", MTD_READ_SIM_OBJ);
						yield JvmKind.REF;
					}
				};
				return canCache ? cacheSlotValue(cb, cacheKey, kind) : kind;
			}
			emitLoadConst(cb, cls, CD_ICLASS);
			cb.loadConstant(idx);
			cb.loadConstant(bit);
			emitLoadConst(cb, fallback, CD_IEXPR);
			final JvmKind kind = switch (sk) {
				case AttributeLayout.SLOT_INT -> {
					cb.invokestatic(CD_RUNTIME, "readGlobalInt", MTD_READ_GLOBAL_INT);
					yield JvmKind.INT;
				}
				case AttributeLayout.SLOT_DOUBLE -> {
					cb.invokestatic(CD_RUNTIME, "readGlobalDouble", MTD_READ_GLOBAL_DOUBLE);
					yield JvmKind.DOUBLE;
				}
				case AttributeLayout.SLOT_BOOL -> {
					cb.invokestatic(CD_RUNTIME, "readGlobalBool", MTD_READ_GLOBAL_BOOL);
					yield JvmKind.BOOL;
				}
				default -> {
					cb.invokestatic(CD_RUNTIME, "readGlobalObj", MTD_READ_GLOBAL_OBJ);
					yield JvmKind.REF;
				}
			};
			return canCache ? cacheSlotValue(cb, cacheKey, kind) : kind;
		}

		private JvmKind tryEmitInlinedOperator(final CodeBuilder cb, final IOperator<?> op,
				final IArtefact.Operator proto, final JvmKind preferred) {
			final String name = op.getName();
			if (name == null || proto.getSignature() == null) return null;
			final int arity = proto.getSignature().size();

			if (arity == 1) return tryEmitUnaryOp(cb, op, name, preferred);
			if (arity == 2) return tryEmitBinaryOp(cb, op, name, preferred);
			if (arity == 3 && IKeyword.POINT.equals(name) && op.getGamlType().id() == IType.POINT) {
				final IExpression<?> a0 = op.arg(0);
				final IExpression<?> a1 = op.arg(1);
				final IExpression<?> a2 = op.arg(2);
				if (a0 != null && a1 != null && a2 != null) {
					emitExprAs(cb, a0, JvmKind.DOUBLE);
					emitExprAs(cb, a1, JvmKind.DOUBLE);
					emitExprAs(cb, a2, JvmKind.DOUBLE);
					cb.invokestatic(CD_RUNTIME, "createPoint3", MTD_CREATE_POINT3);
					return JvmKind.REF;
				}
			}
			if (arity == 3 && "copy_between".equals(name)) {
				final IExpression<?> a0 = op.arg(0);
				final IExpression<?> a1 = op.arg(1);
				final IExpression<?> a2 = op.arg(2);
				if (a0 != null && a1 != null && a2 != null && a0.getGamlType() != null
						&& a0.getGamlType().id() == IType.LIST && a1.getGamlType() != null
						&& a1.getGamlType().id() == IType.INT && a2.getGamlType() != null
						&& a2.getGamlType().id() == IType.INT) {
					cb.aload(SCOPE_SLOT);
					emitExprAs(cb, a0, JvmKind.REF);
					emitExprAs(cb, a1, JvmKind.INT);
					emitExprAs(cb, a2, JvmKind.INT);
					cb.invokestatic(CD_RUNTIME, "listCopyBetween", MTD_LIST_COPY_BETWEEN);
					return JvmKind.REF;
				}
			}
			return null;
		}

		private JvmKind tryEmitUnaryOp(final CodeBuilder cb, final IOperator<?> op, final String name,
				final JvmKind preferred) {
			final IExpression<?> a0 = op.arg(0);
			final JvmKind k0 = inferExprKind(a0);
			final int retId = op.getGamlType().id();
			final boolean isNum0 = k0 == JvmKind.INT || k0 == JvmKind.DOUBLE;

			switch (name) {
				case IKeyword.MINUS -> {
					if (k0 == JvmKind.INT && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						cb.ineg();
						return JvmKind.INT;
					}
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.dneg();
						return JvmKind.DOUBLE;
					}
				}
				case "not", "!" -> {
					if (retId == IType.BOOL) {
						emitExprAs(cb, a0, JvmKind.BOOL);
						cb.iconst_1();
						cb.ixor();
						return JvmKind.BOOL;
					}
				}
				case "abs" -> {
					if (k0 == JvmKind.INT && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "absInt", MTD_I_I);
						return JvmKind.INT;
					}
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "absDouble", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "sqrt" -> {
					if (isNum0 && retId == IType.FLOAT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "sqrt", MTD_SCOPE_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "sin" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "sinDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "cos" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "cosDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "tan" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "tanDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "asin" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "asinDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "acos" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "acosDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "atan" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "atanDeg", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "exp" -> {
					if (isNum0 && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_MATH, "exp", MTD_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "ln" -> {
					if (isNum0 && retId == IType.FLOAT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "ln", MTD_SCOPE_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "log" -> {
					if (isNum0 && retId == IType.FLOAT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "log10", MTD_SCOPE_D_D);
						return JvmKind.DOUBLE;
					}
				}
				case "floor" -> {
					if (isNum0 && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "floorDouble", MTD_D_I);
						return JvmKind.INT;
					}
				}
				case "ceil", "ceiling" -> {
					if (isNum0 && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "ceilDouble", MTD_D_I);
						return JvmKind.INT;
					}
				}
				case "round" -> {
					if (k0 == JvmKind.INT && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						return JvmKind.INT;
					}
					if (k0 == JvmKind.DOUBLE && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "roundDouble", MTD_D_I);
						return JvmKind.INT;
					}
				}
				case IKeyword.INT -> {
					if (retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						return JvmKind.INT;
					}
				}
				case IKeyword.FLOAT -> {
					if (retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						return JvmKind.DOUBLE;
					}
				}
				case IKeyword.WIDTH, IKeyword.HEIGHT -> {
					if (retId == IType.FLOAT && a0.getGamlType() != null
							&& (a0.getGamlType().id() == IType.GEOMETRY || a0.getGamlType().isAgentType())) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.REF);
						cb.invokestatic(CD_RUNTIME, IKeyword.WIDTH.equals(name) ? "shapeWidth" : "shapeHeight",
								MTD_SUM_DOUBLE);
						return JvmKind.DOUBLE;
					}
				}
				case IKeyword.BOOL -> {
					if (retId == IType.BOOL) {
						emitExprAs(cb, a0, JvmKind.BOOL);
						return JvmKind.BOOL;
					}
				}
				case "length" -> {
					if (retId == IType.INT && a0.getGamlType() != null) {
						// #9 pipeline fusion: length(c where pred) -> single-pass count(c, pred) without allocating a list.
						if (a0 instanceof IOperator<?> inner
								&& inner.getPrototype() instanceof IArtefact.Operator ip
								&& resolveIteratorKind(inner, ip) == IteratorKind.WHERE) {
							return emitIteratorCore(cb, IteratorKind.COUNT, extractIteratorEachName(inner),
									inner.arg(1), null, inner.arg(2), IType.INT);
						}
						// Avoid materializing GamlAgent.getAgents() when only its length is requested (e.g. length(world.agents)).
						final IExpression<?> agentsOwner = resolveAgentsOwner(a0);
						if (agentsOwner != null) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, agentsOwner, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "agentsLength", MTD_CONT_LEN);
							return JvmKind.INT;
						}
						if (a0 instanceof IVarExpression<?> ve && !isDotVarAccess(ve)
								&& IKeyword.AGENTS.equals(ve.getName()) && ownerClass != null
								&& ownerClass.isSpecies()) {
							cb.aload(SCOPE_SLOT);
							cb.aload(SELF_SLOT);
							cb.invokestatic(CD_RUNTIME, "agentsLength", MTD_CONT_LEN);
							return JvmKind.INT;
						}
						if (a0.getGamlType().id() == IType.STRING) {
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "stringLength", MTD_STR_LEN);
							return JvmKind.INT;
						}
						if (a0.getGamlType().isContainer()) {
							final IExpression<?> mapTarget = resolveMapKeysOrValuesOwner(a0);
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, mapTarget != null ? mapTarget : a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "containerLength", MTD_CONT_LEN);
							return JvmKind.INT;
						}
					}
				}
				case "sum", "mean" -> {
					final boolean isMean = "mean".equals(name);
					if ((retId == IType.FLOAT || (!isMean && retId == IType.INT))
							&& a0.getGamlType() != null && a0.getGamlType().isContainer()
							&& a0.getGamlType().id() != IType.GRAPH) {
						// #9 pipeline fusion: sum(c collect e) and sum((c where p) collect e) -> single unboxed loop.
						if (a0 instanceof IOperator<?> collectOp
								&& collectOp.getPrototype() instanceof IArtefact.Operator cp
								&& resolveIteratorKind(collectOp, cp) == IteratorKind.COLLECT) {
							final String collectEach = extractIteratorEachName(collectOp);
							final IExpression<?> collectSrc = collectOp.arg(1);
							final IExpression<?> collectBody = collectOp.arg(2);
							final IteratorKind fusedKind = isMean ? IteratorKind.MEAN_OF : IteratorKind.SUM_OF;
							final int targetRet = isMean ? IType.FLOAT : retId;
							if (collectSrc instanceof IOperator<?> whereOp
									&& whereOp.getPrototype() instanceof IArtefact.Operator wp
									&& resolveIteratorKind(whereOp, wp) == IteratorKind.WHERE
									&& java.util.Objects.equals(collectEach, extractIteratorEachName(whereOp))) {
								return emitIteratorCore(cb, fusedKind, collectEach, whereOp.arg(1), whereOp.arg(2),
										collectBody, targetRet);
							}
							return emitIteratorCore(cb, fusedKind, collectEach, collectSrc, null, collectBody,
									targetRet);
						}
						// #9 direct map.values fast path: sum(m.values) / mean(m.values) avoids allocating a
						// GamaListWrapper view and skips Containers.sumOf boxing (handles both dot-var and
						// TypeFieldExpression @getter("values") AST forms).
						final IExpression<?> targetContainer;
						if (a0 instanceof IVarExpression<?> ve && isDotVarAccess(ve)
								&& "values".equals(ve.getVar().literalValue())
								&& ve.getOwner() != null && ve.getOwner().getGamlType() != null
								&& ve.getOwner().getGamlType().id() == IType.MAP) {
							targetContainer = ve.getOwner();
						} else if (a0 instanceof IOperator<?> valOp && "values".equals(valOp.getName())
								&& valOp.getPrototype() instanceof IArtefact.Operator vp
								&& vp.getSignature() != null && vp.getSignature().size() == 1
								&& valOp.arg(0) != null && valOp.arg(0).getGamlType() != null
								&& valOp.arg(0).getGamlType().id() == IType.MAP) {
							targetContainer = valOp.arg(0);
						} else {
							targetContainer = a0;
						}
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, targetContainer, JvmKind.REF);
						if (isMean) {
							cb.invokestatic(CD_RUNTIME, "meanDouble", MTD_SUM_DOUBLE);
							return JvmKind.DOUBLE;
						}
						if (retId == IType.INT) {
							cb.invokestatic(CD_RUNTIME, "sumInt", MTD_SUM_INT);
							return JvmKind.INT;
						}
						cb.invokestatic(CD_RUNTIME, "sumDouble", MTD_SUM_DOUBLE);
						return JvmKind.DOUBLE;
					}
				}
				case "empty" -> {
					if (retId == IType.BOOL && a0.getGamlType() != null) {
						// Fuse empty(c where p) -> none_matches(c, p), short-circuiting with zero list allocation.
						if (a0 instanceof IOperator<?> inner
								&& inner.getPrototype() instanceof IArtefact.Operator ip
								&& resolveIteratorKind(inner, ip) == IteratorKind.WHERE) {
							return emitIteratorCore(cb, IteratorKind.NONE_MATCHES, extractIteratorEachName(inner),
									inner.arg(1), null, inner.arg(2), IType.BOOL);
						}
						if (a0 instanceof IVarExpression<?> ve && !isDotVarAccess(ve)
								&& ve.getCategory() == IVarExpression.Category.TEMP
								&& activeStringBuilders.containsKey(ve.getName())) {
							cb.aload(activeStringBuilders.get(ve.getName()));
							cb.invokevirtual(CD_STRING_BUILDER, "isEmpty", MTD_SB_IS_EMPTY);
							return JvmKind.BOOL;
						}
						if (a0.getGamlType().id() == IType.STRING) {
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "stringEmpty", MTD_STR_EMPTY);
							return JvmKind.BOOL;
						}
						if (a0.getGamlType().isContainer()) {
							final IExpression<?> mapTarget = resolveMapKeysOrValuesOwner(a0);
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, mapTarget != null ? mapTarget : a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "containerEmpty", MTD_CONT_EMPTY);
							return JvmKind.BOOL;
						}
					}
				}
				case "first", "first_of", "last", "last_of" -> {
					final boolean isFirst = "first".equals(name) || "first_of".equals(name);
					// Fuse first(c where p) / last(c where p) -> first_with / last_with with zero list allocation.
					if (a0 instanceof IOperator<?> inner
							&& inner.getPrototype() instanceof IArtefact.Operator ip
							&& resolveIteratorKind(inner, ip) == IteratorKind.WHERE) {
						return emitIteratorCore(cb, isFirst ? IteratorKind.FIRST_WITH : IteratorKind.LAST_WITH,
								extractIteratorEachName(inner), inner.arg(1), null, inner.arg(2), IType.NONE);
					}
					if (a0.getGamlType() != null && a0.getGamlType().id() == IType.LIST) {
						final int elemCt = a0.getGamlType().getContentType() != null
								? a0.getGamlType().getContentType().id() : IType.NONE;
						if (preferred == JvmKind.DOUBLE && elemCt == IType.FLOAT && retId == IType.FLOAT) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, isFirst ? "listFirstDouble" : "listLastDouble", MTD_SUM_DOUBLE);
							return JvmKind.DOUBLE;
						}
						if (preferred == JvmKind.INT && elemCt == IType.INT && retId == IType.INT) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, isFirst ? "listFirstInt" : "listLastInt", MTD_SUM_INT);
							return JvmKind.INT;
						}
					}
				}
				case "min", "max" -> {
					if (a0.getGamlType() != null && a0.getGamlType().isContainer()
							&& a0.getGamlType().id() != IType.GRAPH) {
						final boolean isMin = "min".equals(name);
						// Fuse min([e0, e1, ...]) / max([e0, e1, ...]) on small numeric list literals directly into
						// unboxed Math.min/Math.max, eliminating temporary GamaFloatList/GamaIntList allocations.
						if (a0 instanceof IExpression.List listExpr && (retId == IType.FLOAT || retId == IType.INT)) {
							final IExpression<?>[] elems = listExpr.getElements();
							if (elems != null && elems.length >= 1 && elems.length <= 8) {
								boolean allNumeric = true;
								boolean allInt = true;
								for (final IExpression<?> e : elems) {
									final int eid = e == null || e.getGamlType() == null ? IType.NONE
											: e.getGamlType().id();
									if (eid != IType.INT && eid != IType.FLOAT) {
										allNumeric = false;
										break;
									}
									if (eid != IType.INT) { allInt = false; }
								}
								if (allNumeric) {
									final String mathName = isMin ? "min" : "max";
									if (allInt && retId == IType.INT) {
										emitExprAs(cb, elems[0], JvmKind.INT);
										for (int i = 1; i < elems.length; i++) {
											emitExprAs(cb, elems[i], JvmKind.INT);
											cb.invokestatic(CD_MATH, mathName, MTD_II_I);
										}
										return JvmKind.INT;
									}
									emitExprAs(cb, elems[0], JvmKind.DOUBLE);
									for (int i = 1; i < elems.length; i++) {
										emitExprAs(cb, elems[i], JvmKind.DOUBLE);
										cb.invokestatic(CD_MATH, mathName, MTD_DD_D);
									}
									return JvmKind.DOUBLE;
								}
							}
						}
						if (preferred == JvmKind.DOUBLE && (retId == IType.FLOAT || retId == IType.INT)) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, isMin ? "listMinDouble" : "listMaxDouble", MTD_SUM_DOUBLE);
							return JvmKind.DOUBLE;
						}
						if (preferred == JvmKind.INT && retId == IType.INT) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, isMin ? "listMinInt" : "listMaxInt", MTD_SUM_INT);
							return JvmKind.INT;
						}
					}
				}
				default -> {}
			}
			return null;
		}

		private static IExpression<?> resolveAgentsOwner(final IExpression<?> expr) {
			if (expr instanceof IVarExpression<?> ve && isDotVarAccess(ve)
					&& IKeyword.AGENTS.equals(ve.getVar().literalValue())
					&& ve.getOwner() != null && ve.getOwner().getGamlType() != null
					&& ve.getOwner().getGamlType().isAgentType())
				return ve.getOwner();
			if (expr instanceof IOperator<?> op && IKeyword.AGENTS.equals(op.getName())
					&& op.getPrototype() instanceof IArtefact.Operator ap
					&& ap.getSignature() != null && ap.getSignature().size() == 1
					&& op.arg(0) != null && op.arg(0).getGamlType() != null
					&& op.arg(0).getGamlType().isAgentType())
				return op.arg(0);
			return null;
		}

		private static IExpression<?> resolveMapKeysOwner(final IExpression<?> expr) {
			if (expr instanceof IVarExpression<?> ve && isDotVarAccess(ve)
					&& "keys".equals(ve.getVar().literalValue())
					&& ve.getOwner() != null && ve.getOwner().getGamlType() != null
					&& ve.getOwner().getGamlType().id() == IType.MAP)
				return ve.getOwner();
			if (expr instanceof IOperator<?> op && "keys".equals(op.getName())
					&& op.getPrototype() instanceof IArtefact.Operator ap
					&& ap.getSignature() != null && ap.getSignature().size() == 1
					&& op.arg(0) != null && op.arg(0).getGamlType() != null
					&& op.arg(0).getGamlType().id() == IType.MAP)
				return op.arg(0);
			return null;
		}

		private static IExpression<?> resolveMapKeysOrValuesOwner(final IExpression<?> expr) {
			final IExpression<?> k = resolveMapKeysOwner(expr);
			if (k != null) return k;
			if (expr instanceof IVarExpression<?> ve && isDotVarAccess(ve)
					&& "values".equals(ve.getVar().literalValue())
					&& ve.getOwner() != null && ve.getOwner().getGamlType() != null
					&& ve.getOwner().getGamlType().id() == IType.MAP)
				return ve.getOwner();
			if (expr instanceof IOperator<?> op && "values".equals(op.getName())
					&& op.getPrototype() instanceof IArtefact.Operator ap
					&& ap.getSignature() != null && ap.getSignature().size() == 1
					&& op.arg(0) != null && op.arg(0).getGamlType() != null
					&& op.arg(0).getGamlType().id() == IType.MAP)
				return op.arg(0);
			return null;
		}

		private static boolean exprHasActionCall(final IExpression<?> expr) {
			if (expr == null) return false;
			return expr.findAny(e -> e instanceof IExpression.ActionCall);
		}

		/**
		 * Conservative check for whether a loop body could structurally modify a map (add/put/remove or call an
		 * action/ask/create). Only when false may {@code loop k over: m.keys} iterate {@code m.keySet()} directly.
		 */
		private static boolean stmtsMayMutateMap(final IStatement[] stmts) {
			if (stmts == null) return false;
			for (final IStatement s : stmts) {
				if (s == null) { continue; }
				final String kw = s.getKeyword();
				if (kw == null) return true;
				switch (kw) {
					case IKeyword.LET, IKeyword.SET -> {
						final IExpression<?> val = s.getFacet(IKeyword.VALUE);
						if (exprHasActionCall(val)) return true;
						final IExpression<?> item = s.getFacet(IKeyword.ITEM);
						if (item instanceof IOperator<?> || exprHasActionCall(item)) return true;
					}
					case IKeyword.IF -> {
						if (exprHasActionCall(s.getFacet(IKeyword.CONDITION))) return true;
						if (s instanceof gama.gaml.statements.IfStatement ifs) {
							if (stmtsMayMutateMap(ifs.getCommands())) return true;
							final IStatement elseSt = ifs.alt;
							if (elseSt != null && stmtsMayMutateMap(new IStatement[] { elseSt })) return true;
						} else {
							return true;
						}
					}
					case IKeyword.ELSE -> {
						if (s instanceof gama.api.gaml.statements.AbstractStatementSequence seq) {
							if (stmtsMayMutateMap(seq.getCommands())) return true;
						} else {
							return true;
						}
					}
					case IKeyword.LOOP -> {
						if (exprHasActionCall(s.getFacet(IKeyword.FROM))
								|| exprHasActionCall(s.getFacet(IKeyword.TO))
								|| exprHasActionCall(s.getFacet(IKeyword.STEP))
								|| exprHasActionCall(s.getFacet(IKeyword.OVER))
								|| exprHasActionCall(s.getFacet(IKeyword.TIMES))
								|| exprHasActionCall(s.getFacet(IKeyword.WHILE)))
							return true;
						if (s instanceof gama.api.gaml.statements.AbstractStatementSequence seq) {
							if (stmtsMayMutateMap(seq.getCommands())) return true;
						} else {
							return true;
						}
					}
					case IKeyword.RETURN -> {
						if (exprHasActionCall(s.getFacet(IKeyword.VALUE))) return true;
					}
					case IKeyword.BREAK, IKeyword.CONTINUE -> {}
					default -> {
						return true;
					}
				}
			}
			return false;
		}

		private JvmKind emitPointAddSub(final CodeBuilder cb, final IExpression<?> a0, final IExpression<?> a1,
				final boolean add) {
			if (a1 instanceof IOperator<?> ptOp && IKeyword.POINT.equals(ptOp.getName())
					&& ptOp.getPrototype() instanceof IArtefact.Operator ptProto && ptProto.getSignature() != null) {
				final int ptArity = ptProto.getSignature().size();
				if ((ptArity == 2 || ptArity == 3) && ptOp.arg(0) != null && ptOp.arg(1) != null
						&& (ptArity == 2 || ptOp.arg(2) != null)) {
					// Fuse p +/- {dx, dy[, dz]} to avoid allocating the temporary offset GamaPoint.
					cb.aload(SCOPE_SLOT);
					emitExprAs(cb, a0, JvmKind.REF);
					emitExprAs(cb, ptOp.arg(0), JvmKind.DOUBLE);
					emitExprAs(cb, ptOp.arg(1), JvmKind.DOUBLE);
					if (ptArity == 3) {
						emitExprAs(cb, ptOp.arg(2), JvmKind.DOUBLE);
					} else {
						cb.dconst_0();
					}
					cb.invokestatic(CD_RUNTIME, add ? "pointPlus3" : "pointMinus3", MTD_POINT_OFFSET3);
					return JvmKind.REF;
				}
			}
			cb.aload(SCOPE_SLOT);
			emitExprAs(cb, a0, JvmKind.REF);
			emitExprAs(cb, a1, JvmKind.REF);
			cb.invokestatic(CD_RUNTIME, add ? "pointPlus" : "pointMinus", MTD_POINT_BIN);
			return JvmKind.REF;
		}

		private static boolean isStringPlusOp(final IExpression<?> expr) {
			if (!(expr instanceof IOperator<?> op)) return false;
			if (!IKeyword.PLUS.equals(op.getName())) return false;
			final IType<?> rt = op.getGamlType();
			if (rt == null || rt.id() != IType.STRING) return false;
			if (!(op.getPrototype() instanceof IArtefact.Operator proto)) return false;
			final var sig = proto.getSignature();
			if (sig == null || sig.size() != 2 || sig.get(0) == null || sig.get(0).id() != IType.STRING) return false;
			return op.arg(0) != null && op.arg(1) != null;
		}

		private static List<IExpression<?>> flattenStringPlusChain(final IOperator<?> root) {
			final List<IExpression<?>> rev = new ArrayList<>(4);
			IExpression<?> cur = root;
			while (isStringPlusOp(cur)) {
				final IOperator<?> cop = (IOperator<?>) cur;
				rev.add(cop.arg(1));
				cur = cop.arg(0);
			}
			rev.add(cur);
			Collections.reverse(rev);
			return rev;
		}

		private JvmKind emitStringConcatChain(final CodeBuilder cb, final List<IExpression<?>> parts) {
			final int sbSlot = allocLocal(JvmKind.REF);
			final int extraHint = Math.max(32, (parts.size() - 1) * 16);
			cb.aload(SCOPE_SLOT);
			emitExprAs(cb, parts.get(0), JvmKind.REF);
			cb.loadConstant(extraHint);
			cb.invokestatic(CD_RUNTIME, "newStringBuilder", MTD_NEW_SB);
			cb.astore(sbSlot);
			for (int i = 1; i < parts.size(); i++) { emitAppendToSb(cb, sbSlot, parts.get(i)); }
			cb.aload(sbSlot);
			cb.invokevirtual(CD_STRING_BUILDER, "toString", MTD_SB_TO_STRING);
			return JvmKind.REF;
		}

		private void emitAppendToSb(final CodeBuilder cb, final int sbSlot, final IExpression<?> part) {
			if (isSafeCompileTimeConst(part) && part.getConstValue() instanceof String lit) {
				if (!lit.isEmpty()) {
					cb.aload(sbSlot);
					cb.loadConstant(lit);
					cb.invokevirtual(CD_STRING_BUILDER, "append", MTD_SB_APPEND_STR);
					cb.pop();
				}
				return;
			}
			final int iterMark = nextLocalSlot;
			final JvmKind pk = inferExprKind(part);
			switch (pk) {
				case INT -> {
					final int tmp = allocLocal(JvmKind.INT);
					emitExprAs(cb, part, JvmKind.INT);
					cb.istore(tmp);
					cb.aload(sbSlot);
					cb.iload(tmp);
					cb.invokevirtual(CD_STRING_BUILDER, "append", MTD_SB_APPEND_INT);
					cb.pop();
				}
				case DOUBLE -> {
					final int tmp = allocLocal(JvmKind.DOUBLE);
					emitExprAs(cb, part, JvmKind.DOUBLE);
					cb.dstore(tmp);
					cb.aload(sbSlot);
					cb.dload(tmp);
					cb.invokevirtual(CD_STRING_BUILDER, "append", MTD_SB_APPEND_DOUBLE);
					cb.pop();
				}
				case BOOL -> {
					final int tmp = allocLocal(JvmKind.BOOL);
					emitExprAs(cb, part, JvmKind.BOOL);
					cb.istore(tmp);
					cb.aload(sbSlot);
					cb.iload(tmp);
					cb.invokevirtual(CD_STRING_BUILDER, "append", MTD_SB_APPEND_BOOL);
					cb.pop();
				}
				case REF -> {
					final int tmp = allocLocal(JvmKind.REF);
					emitExprAs(cb, part, JvmKind.REF);
					cb.astore(tmp);
					cb.aload(sbSlot);
					cb.aload(SCOPE_SLOT);
					cb.aload(tmp);
					cb.invokestatic(CD_RUNTIME, "appendGamlString", MTD_APPEND_GAML_STR);
					cb.pop();
				}
			}
			nextLocalSlot = minLiveSlotAfter(iterMark);
		}

		private static boolean isTempVarNamed(final IExpression<?> expr, final String name) {
			return expr instanceof IVarExpression<?> ve && !isDotVarAccess(ve)
					&& ve.getCategory() == IVarExpression.Category.TEMP && name.equals(ve.getName());
		}

		private static boolean isEmptyStringLiteral(final IExpression<?> expr) {
			return isSafeCompileTimeConst(expr) && expr.getConstValue() instanceof String s && s.isEmpty();
		}

		private static boolean exprReferencesTemp(final IExpression<?> expr, final String name) {
			if (expr == null) return false;
			return expr.findAny(e -> isTempVarNamed(e, name));
		}

		/**
		 * Returns the suffix expressions appended to {@code varName} in {@code varName + e1 + ...} or
		 * {@code "" + varName + e1 + ...}, or {@code null} if {@code rhs} is not a pure self-append.
		 */
		private static List<IExpression<?>> extractStringAppendParts(final String varName, final IExpression<?> rhs) {
			if (!isStringPlusOp(rhs)) return null;
			final List<IExpression<?>> parts = flattenStringPlusChain((IOperator<?>) rhs);
			final int startIdx;
			if (parts.size() >= 2 && isTempVarNamed(parts.get(0), varName)) {
				startIdx = 1;
			} else if (parts.size() >= 3 && isEmptyStringLiteral(parts.get(0))
					&& isTempVarNamed(parts.get(1), varName)) {
				startIdx = 2;
			} else {
				return null;
			}
			for (int i = startIdx; i < parts.size(); i++) {
				if (exprReferencesTemp(parts.get(i), varName)) return null;
			}
			return parts.subList(startIdx, parts.size());
		}

		private List<String> findPromotableStringLocals(final IStatement[] body, final IExpression<?>... headerExprs) {
			if (body == null || body.length == 0 || jvmLocals.isEmpty()) return Collections.emptyList();
			final Set<String> candidates = new LinkedHashSet<>();
			collectStringAppendCandidates(body, candidates);
			if (candidates.isEmpty()) return Collections.emptyList();
			final List<String> valid = new ArrayList<>(candidates.size());
			for (final String v : candidates) {
				boolean ok = true;
				for (final IExpression<?> h : headerExprs) {
					if (exprReferencesTemp(h, v)) {
						ok = false;
						break;
					}
				}
				if (ok && isStringBuilderPromotableInStmts(body, v)) { valid.add(v); }
			}
			return valid;
		}

		private void collectStringAppendCandidates(final IStatement[] stmts, final Set<String> out) {
			if (stmts == null) return;
			for (final IStatement s : stmts) {
				if (s == null) { continue; }
				final String kw = s.getKeyword();
				if (IKeyword.SET.equals(kw)) {
					final IExpression<?> n = s.getFacet(IKeyword.NAME);
					final IExpression<?> v = s.getFacet(IKeyword.VALUE);
					if (n instanceof IVarExpression<?> ve && !isDotVarAccess(ve)
							&& ve.getCategory() == IVarExpression.Category.TEMP
							&& ve.getGamlType() != null && ve.getGamlType().id() == IType.STRING
							&& jvmLocals.containsKey(ve.getName())
							&& !activeStringBuilders.containsKey(ve.getName())
							&& extractStringAppendParts(ve.getName(), v) != null) {
						out.add(ve.getName());
					}
				} else if (IKeyword.IF.equals(kw) && s instanceof gama.gaml.statements.IfStatement ifs) {
					collectStringAppendCandidates(ifs.getCommands(), out);
					if (ifs.alt != null) { collectStringAppendCandidates(new IStatement[] { ifs.alt }, out); }
				} else if (IKeyword.ELSE.equals(kw) && s instanceof AbstractStatementSequence seq) {
					collectStringAppendCandidates(seq.getCommands(), out);
				} else if (IKeyword.LOOP.equals(kw) && s instanceof AbstractStatementSequence seq) {
					collectStringAppendCandidates(seq.getCommands(), out);
				}
			}
		}

		private static boolean exprOnlyUsesTempInEmpty(final IExpression<?> expr, final String varName) {
			if (expr == null || !exprReferencesTemp(expr, varName)) return true;
			if (expr instanceof IOperator<?> op && "empty".equals(op.getName())
					&& op.getPrototype() instanceof IArtefact.Operator proto
					&& proto.getSignature() != null && proto.getSignature().size() == 1
					&& isTempVarNamed(op.arg(0), varName))
				return true;
			if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
					&& proto.getSignature() != null) {
				final int arity = proto.getSignature().size();
				for (int i = 0; i < arity; i++) {
					if (!exprOnlyUsesTempInEmpty(op.arg(i), varName)) return false;
				}
				return true;
			}
			return false;
		}

		private static boolean isStringBuilderPromotableInStmts(final IStatement[] stmts, final String varName) {
			if (stmts == null) return true;
			for (final IStatement s : stmts) {
				if (s == null || s.getClass() == ArgStatement.class) { continue; }
				final String kw = s.getKeyword();
				if (kw == null || IKeyword.RETURN.equals(kw)) return false;
				switch (kw) {
					case IKeyword.SET -> {
						final IExpression<?> n = s.getFacet(IKeyword.NAME);
						final IExpression<?> v = s.getFacet(IKeyword.VALUE);
						if (isTempVarNamed(n, varName)) {
							if (extractStringAppendParts(varName, v) == null && exprReferencesTemp(v, varName))
								return false;
						} else {
							if (exprReferencesTemp(n, varName) || !exprOnlyUsesTempInEmpty(v, varName)) return false;
						}
					}
					case IKeyword.LET -> {
						final IExpression<?> n = s.getFacet(IKeyword.NAME);
						final IExpression<?> v = s.getFacet(IKeyword.VALUE);
						if (isTempVarNamed(n, varName) || !exprOnlyUsesTempInEmpty(v, varName)) return false;
					}
					case IKeyword.IF -> {
						if (!exprOnlyUsesTempInEmpty(s.getFacet(IKeyword.CONDITION), varName)) return false;
						if (s instanceof gama.gaml.statements.IfStatement ifs) {
							if (!isStringBuilderPromotableInStmts(ifs.getCommands(), varName)) return false;
							if (ifs.alt != null && !isStringBuilderPromotableInStmts(new IStatement[] { ifs.alt }, varName))
								return false;
						} else {
							return false;
						}
					}
					case IKeyword.ELSE -> {
						if (s instanceof AbstractStatementSequence seq) {
							if (!isStringBuilderPromotableInStmts(seq.getCommands(), varName)) return false;
						} else {
							return false;
						}
					}
					case IKeyword.LOOP -> {
						if (exprReferencesTemp(s.getFacet(IKeyword.FROM), varName)
								|| exprReferencesTemp(s.getFacet(IKeyword.TO), varName)
								|| exprReferencesTemp(s.getFacet(IKeyword.STEP), varName)
								|| exprReferencesTemp(s.getFacet(IKeyword.OVER), varName)
								|| exprReferencesTemp(s.getFacet(IKeyword.TIMES), varName)
								|| !exprOnlyUsesTempInEmpty(s.getFacet(IKeyword.WHILE), varName))
							return false;
						if (s instanceof AbstractStatementSequence seq) {
							if (!isStringBuilderPromotableInStmts(seq.getCommands(), varName)) return false;
						} else {
							return false;
						}
					}
					case IKeyword.BREAK, IKeyword.CONTINUE -> {}
					default -> {
						// Any other statement (do, ask, write, add, put, remove, etc.) is safe as long as none of its
						// facets read or write varName (varName is a non-escaping JVM local, invisible to callees).
						final var desc = s.getDescription();
						if (desc == null) return false;
						final boolean[] bad = { false };
						desc.visitFacets((k, f) -> {
							if (f != null && exprReferencesTemp(f.getExpression(), varName)) {
								bad[0] = true;
								return false;
							}
							return true;
						});
						if (bad[0]) return false;
						if (s instanceof AbstractStatementSequence seq
								&& !isStringBuilderPromotableInStmts(seq.getCommands(), varName))
							return false;
					}
				}
			}
			return true;
		}

		private static IExpression<?> resolveLocationOwner(final IExpression<?> expr) {
			if (expr instanceof IVarExpression<?> ve && isDotVarAccess(ve)
					&& IKeyword.LOCATION.equals(ve.getVar().literalValue())
					&& ve.getOwner() != null && ve.getOwner().getGamlType() != null
					&& (ve.getOwner().getGamlType().isAgentType() || ve.getOwner().getGamlType().id() == IType.GEOMETRY))
				return ve.getOwner();
			if (expr instanceof IOperator<?> op && IKeyword.LOCATION.equals(op.getName())
					&& op.getPrototype() instanceof IArtefact.Operator ap
					&& ap.getSignature() != null && ap.getSignature().size() == 1
					&& op.arg(0) != null && op.arg(0).getGamlType() != null
					&& (op.arg(0).getGamlType().isAgentType() || op.arg(0).getGamlType().id() == IType.GEOMETRY))
				return op.arg(0);
			return null;
		}

		/**
		 * True when {@code valExpr} is statically guaranteed to produce a JVM value that {@link BytecodeRuntime#castLocal}
		 * would return unchanged (exact immutable target type or {@code null}), allowing the redundant cast call to be
		 * elided on {@code SLOT_OBJECT} writes.
		 */
		private boolean canSkipObjectCast(final IType<?> targetType, final IExpression<?> valExpr) {
			if (targetType == null || targetType.id() == IType.NONE) return true;
			if (valExpr == null) return false;
			final int id = targetType.id();
			if (id == IType.STRING) {
				if (isSafeCompileTimeConst(valExpr)) {
					final Object cv = valExpr.getConstValue();
					return cv == null || cv instanceof String;
				}
				return isStringPlusOp(valExpr);
			}
			if (id == IType.POINT) {
				if (isSafeCompileTimeConst(valExpr)) {
					final Object cv = valExpr.getConstValue();
					return cv == null || cv instanceof gama.api.types.geometry.IPoint;
				}
				if (valExpr instanceof IOperator<?> op) {
					final String n = op.getName();
					final IType<?> rt = op.getGamlType();
					if (rt != null && rt.id() == IType.POINT)
						return IKeyword.POINT.equals(n) || IKeyword.PLUS.equals(n) || IKeyword.MINUS.equals(n);
				}
			}
			return false;
		}

		private JvmKind tryEmitBinaryOp(final CodeBuilder cb, final IOperator<?> op, final String name,
				final JvmKind preferred) {
			final IExpression<?> a0 = op.arg(0);
			final IExpression<?> a1 = op.arg(1);
			final JvmKind k0 = inferExprKind(a0);
			final JvmKind k1 = inferExprKind(a1);
			final int retId = op.getGamlType().id();
			final boolean bothNum = (k0 == JvmKind.INT || k0 == JvmKind.DOUBLE)
					&& (k1 == JvmKind.INT || k1 == JvmKind.DOUBLE);
			final boolean bothInt = k0 == JvmKind.INT && k1 == JvmKind.INT;

			switch (name) {
				case IKeyword.POINT -> {
					if (retId == IType.POINT && a0 != null && a1 != null) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "createPoint2", MTD_CREATE_POINT2);
						return JvmKind.REF;
					}
				}
				case IKeyword.PLUS -> {
					if (bothInt && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.iadd();
						return JvmKind.INT;
					}
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.dadd();
						return JvmKind.DOUBLE;
					}
					if (retId == IType.POINT && a0 != null && a1 != null && a0.getGamlType() != null
							&& a1.getGamlType() != null && a0.getGamlType().id() == IType.POINT
							&& a1.getGamlType().id() == IType.POINT) {
						return emitPointAddSub(cb, a0, a1, true);
					}
					if (retId == IType.STRING && isStringPlusOp(op)) {
						final List<IExpression<?>> parts = flattenStringPlusChain(op);
						// Flatten multi-part string `+` chains (or string + primitive) into a single StringBuilder
						// so N-way concatenations allocate once instead of copying the prefix N times.
						if (parts.size() >= 3 || (parts.size() == 2 && inferExprKind(parts.get(1)) != JvmKind.REF)) {
							return emitStringConcatChain(cb, parts);
						}
					}
				}
				case IKeyword.MINUS -> {
					if (bothInt && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.isub();
						return JvmKind.INT;
					}
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.dsub();
						return JvmKind.DOUBLE;
					}
					if (retId == IType.POINT && a0 != null && a1 != null && a0.getGamlType() != null
							&& a1.getGamlType() != null && a0.getGamlType().id() == IType.POINT
							&& a1.getGamlType().id() == IType.POINT) {
						return emitPointAddSub(cb, a0, a1, false);
					}
				}
				case IKeyword.MULTIPLY -> {
					if (bothInt && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.imul();
						return JvmKind.INT;
					}
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.dmul();
						return JvmKind.DOUBLE;
					}
				}
				case IKeyword.DIVIDE -> {
					if (bothNum && retId == IType.FLOAT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.invokestatic(CD_RUNTIME, "divDouble", MTD_DIV_DOUBLE);
						return JvmKind.DOUBLE;
					}
				}
				case "div" -> {
					if (bothInt && retId == IType.INT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "divInt", MTD_DIV_INT);
						return JvmKind.INT;
					}
				}
				case "mod" -> {
					if (bothInt && retId == IType.INT) {
						cb.aload(SCOPE_SLOT);
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.invokestatic(CD_RUNTIME, "modInt", MTD_DIV_INT);
						return JvmKind.INT;
					}
				}
				case "^" -> {
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.invokestatic(CD_MATH, "pow", MTD_DD_D);
						return JvmKind.DOUBLE;
					}
				}
				case "min" -> {
					if (bothInt && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.invokestatic(CD_MATH, "min", MTD_II_I);
						return JvmKind.INT;
					}
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.invokestatic(CD_MATH, "min", MTD_DD_D);
						return JvmKind.DOUBLE;
					}
				}
				case "max" -> {
					if (bothInt && retId == IType.INT) {
						emitExprAs(cb, a0, JvmKind.INT);
						emitExprAs(cb, a1, JvmKind.INT);
						cb.invokestatic(CD_MATH, "max", MTD_II_I);
						return JvmKind.INT;
					}
					if (bothNum && retId == IType.FLOAT) {
						emitExprAs(cb, a0, JvmKind.DOUBLE);
						emitExprAs(cb, a1, JvmKind.DOUBLE);
						cb.invokestatic(CD_MATH, "max", MTD_DD_D);
						return JvmKind.DOUBLE;
					}
				}
				case "<", "<=", ">", ">=" -> {
					// Comparison.* returns false when either operand is nil; only inline unboxed comparisons when
					// both operands are guaranteed non-null so nil is never coerced to 0/0.0.
					if (retId == IType.BOOL && bothNum && isGuaranteedNonNull(a0) && isGuaranteedNonNull(a1)) {
						return emitNumericComparison(cb, name, a0, a1, bothInt);
					}
				}
				case "=", "!=" -> {
					if (retId == IType.BOOL) {
						final boolean invert = "!=".equals(name);
						if (isGuaranteedNonNull(a0) && isGuaranteedNonNull(a1)) {
							if (bothInt) {
								return emitIntEquality(cb, a0, a1, invert);
							}
							if (bothNum) {
								emitExprAs(cb, a0, JvmKind.DOUBLE);
								emitExprAs(cb, a1, JvmKind.DOUBLE);
								cb.invokestatic(CD_RUNTIME, "eqDouble", MTD_DD_Z);
								if (invert) {
									cb.iconst_1();
									cb.ixor();
								}
								return JvmKind.BOOL;
							}
							if (k0 == JvmKind.BOOL && k1 == JvmKind.BOOL) {
								return emitIntEquality(cb, a0, a1, invert);
							}
						}
						// Inline Comparison.equal/different(Object, Object) — avoids guardWithCatch MethodHandle
						// dispatch, Boolean boxing, and BytecodeRuntime.toBool in hot nil and string checks.
						if (op.getPrototype() instanceof IArtefact.Operator proto && isGenericObjectSignature(proto)) {
							if (isNilConst(a1)) return emitNilCheck(cb, a0, invert);
							if (isNilConst(a0)) return emitNilCheck(cb, a1, invert);
							emitExprAs(cb, a0, JvmKind.REF);
							emitExprAs(cb, a1, JvmKind.REF);
							cb.invokestatic(CD_OBJECTS, "equals", MTD_OBJECTS_EQUALS);
							if (invert) {
								cb.iconst_1();
								cb.ixor();
							}
							return JvmKind.BOOL;
						}
					}
				}
				case "and" -> {
					if (retId == IType.BOOL) {
						// Short-circuit AND: evaluate right operand only when left is true.
						final Label falseLabel = cb.newLabel();
						final Label done = cb.newLabel();
						emitExprAs(cb, a0, JvmKind.BOOL);
						cb.ifeq(falseLabel);
						final Map<Long, LocalSlot> snap = snapshotSlotCache();
						emitExprAs(cb, a1, JvmKind.BOOL);
						final Map<Long, LocalSlot> afterRhs = snapshotSlotCache();
						cb.goto_(done);
						cb.labelBinding(falseLabel);
						cb.iconst_0();
						cb.labelBinding(done);
						mergeSlotCache(snap, afterRhs, snap);
						return JvmKind.BOOL;
					}
				}
				case "or" -> {
					if (retId == IType.BOOL) {
						// Short-circuit OR: evaluate right operand only when left is false.
						final Label trueLabel = cb.newLabel();
						final Label done = cb.newLabel();
						emitExprAs(cb, a0, JvmKind.BOOL);
						cb.ifne(trueLabel);
						final Map<Long, LocalSlot> snap = snapshotSlotCache();
						emitExprAs(cb, a1, JvmKind.BOOL);
						final Map<Long, LocalSlot> afterRhs = snapshotSlotCache();
						cb.goto_(done);
						cb.labelBinding(trueLabel);
						cb.iconst_1();
						cb.labelBinding(done);
						mergeSlotCache(snap, afterRhs, snap);
						return JvmKind.BOOL;
					}
				}
				case "xor" -> {
					if (retId == IType.BOOL) {
						emitExprAs(cb, a0, JvmKind.BOOL);
						emitExprAs(cb, a1, JvmKind.BOOL);
						cb.ixor();
						return JvmKind.BOOL;
					}
				}
				case "?" -> {
					// Ternary operator: a0 ? (a1 is ':' with trueExpr, falseExpr)
					if (a1 instanceof IOperator<?> colonOp && ":".equals(colonOp.getName())) {
						final IExpression<?> trueExpr = colonOp.arg(0);
						final IExpression<?> falseExpr = colonOp.arg(1);
						final JvmKind resKind = JvmKind.ofType(op.getGamlType());
						final Label elseLabel = cb.newLabel();
						final Label done = cb.newLabel();
						emitExprAs(cb, a0, JvmKind.BOOL);
						cb.ifeq(elseLabel);
						final Map<Long, LocalSlot> snap = snapshotSlotCache();
						emitExprAs(cb, trueExpr, resKind);
						final Map<Long, LocalSlot> afterTrue = snapshotSlotCache();
						cb.goto_(done);
						cb.labelBinding(elseLabel);
						restoreSlotCache(snap);
						emitExprAs(cb, falseExpr, resKind);
						final Map<Long, LocalSlot> afterFalse = snapshotSlotCache();
						cb.labelBinding(done);
						mergeSlotCache(snap, afterTrue, afterFalse);
						return resKind;
					}
				}
				case "internal_at" -> {
					if (a1 instanceof IExpression.List idxList && a0.getGamlType() != null) {
						final IExpression<?>[] elems = idxList.getElements();
						final int contId = a0.getGamlType().id();
						if (elems != null && elems.length == 1 && elems[0] != null) {
							if (contId == IType.LIST && elems[0].getGamlType() != null
									&& elems[0].getGamlType().id() == IType.INT) {
								final int elemCtId = a0.getGamlType().getContentType() != null
										? a0.getGamlType().getContentType().id() : IType.NONE;
								final int resTypeId = op.getGamlType() != null ? op.getGamlType().id() : IType.NONE;
								cb.aload(SCOPE_SLOT);
								emitExprAs(cb, a0, JvmKind.REF);
								emitExprAs(cb, elems[0], JvmKind.INT);
								if (elemCtId == IType.INT && resTypeId == IType.INT) {
									cb.invokestatic(CD_RUNTIME, "listAtIntPrimitive", MTD_LIST_AT_INT_PRIM);
									return JvmKind.INT;
								}
								if (elemCtId == IType.FLOAT && resTypeId == IType.FLOAT) {
									cb.invokestatic(CD_RUNTIME, "listAtDoublePrimitive", MTD_LIST_AT_DBL_PRIM);
									return JvmKind.DOUBLE;
								}
								cb.invokestatic(CD_RUNTIME, "listAtInt", MTD_LIST_AT_INT);
								return JvmKind.REF;
							}
							if (contId == IType.MAP) {
								return emitMapAt(cb, a0, elems[0], preferred);
							}
						} else if (elems != null && elems.length == 2 && elems[0] != null && elems[1] != null
								&& (contId == IType.MATRIX || contId == IType.FIELD)
								&& elems[0].getGamlType() != null && elems[0].getGamlType().id() == IType.INT
								&& elems[1].getGamlType() != null && elems[1].getGamlType().id() == IType.INT) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							emitExprAs(cb, elems[0], JvmKind.INT);
							emitExprAs(cb, elems[1], JvmKind.INT);
							cb.invokestatic(CD_RUNTIME, "matrixAtInt", MTD_MATRIX_AT_INT);
							return JvmKind.REF;
						}
					}
				}
				case IKeyword.AT, "@" -> {
					if (a0.getGamlType() != null) {
						final int contId = a0.getGamlType().id();
						if (contId == IType.LIST && a1.getGamlType() != null && a1.getGamlType().id() == IType.INT) {
							final int elemCtId = a0.getGamlType().getContentType() != null
									? a0.getGamlType().getContentType().id() : IType.NONE;
							final int resTypeId = op.getGamlType() != null ? op.getGamlType().id() : IType.NONE;
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, a0, JvmKind.REF);
							emitExprAs(cb, a1, JvmKind.INT);
							if (elemCtId == IType.INT && resTypeId == IType.INT) {
								cb.invokestatic(CD_RUNTIME, "listAtIntPrimitive", MTD_LIST_AT_INT_PRIM);
								return JvmKind.INT;
							}
							if (elemCtId == IType.FLOAT && resTypeId == IType.FLOAT) {
								cb.invokestatic(CD_RUNTIME, "listAtDoublePrimitive", MTD_LIST_AT_DBL_PRIM);
								return JvmKind.DOUBLE;
							}
							cb.invokestatic(CD_RUNTIME, "listAtInt", MTD_LIST_AT_INT);
							return JvmKind.REF;
						}
						if (contId == IType.MAP) {
							return emitMapAt(cb, a0, a1, preferred);
						}
					}
				}
				case "in" -> {
					if (retId == IType.BOOL) {
						final IExpression<?> mapOwner = resolveMapKeysOwner(a1);
						if (mapOwner != null) {
							// Evaluate key (a0) before map (a1) to preserve left-to-right GAML operand order.
							final int keySlot = allocLocal(JvmKind.REF);
							emitExprAs(cb, a0, JvmKind.REF);
							cb.astore(keySlot);
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, mapOwner, JvmKind.REF);
							cb.aload(keySlot);
							cb.invokestatic(CD_RUNTIME, "mapContainsKey", MTD_MAP_CONTAINS_KEY);
							return JvmKind.BOOL;
						}
					}
				}
				case "contains" -> {
					if (retId == IType.BOOL) {
						final IExpression<?> mapOwner = resolveMapKeysOwner(a0);
						if (mapOwner != null) {
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, mapOwner, JvmKind.REF);
							emitExprAs(cb, a1, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "mapContainsKey", MTD_MAP_CONTAINS_KEY);
							return JvmKind.BOOL;
						}
					}
				}
				case "distance_to" -> {
					if (retId == IType.FLOAT && a0.getGamlType() != null && a1.getGamlType() != null
							&& a0.getGamlType().id() == IType.POINT && a1.getGamlType().id() == IType.POINT) {
						final IExpression<?> loc0 = resolveLocationOwner(a0);
						final IExpression<?> loc1 = resolveLocationOwner(a1);
						if (loc0 != null || loc1 != null) {
							// Read cached centroids without cloning defensive GamaPoint copies.
							cb.aload(SCOPE_SLOT);
							emitExprAs(cb, loc0 != null ? loc0 : a0, JvmKind.REF);
							emitExprAs(cb, loc1 != null ? loc1 : a1, JvmKind.REF);
							cb.invokestatic(CD_RUNTIME, "distanceBetweenLocations", MTD_DIST_LOC);
							return JvmKind.DOUBLE;
						}
					}
				}
				default -> {}
			}
			return null;
		}

		/**
		 * Hoists {@code key == null ? 0 : key.hashCode()} once before an iterator/fold loop for every loop-invariant
		 * JVM local key used in {@code map[k]} lookups inside {@code expr1}/{@code expr2}.
		 */
		private List<Integer> hoistLoopMapKeyHashes(final CodeBuilder cb, final IExpression<?> expr1,
				final IExpression<?> expr2) {
			List<Integer> hoisted = null;
			final Set<Integer> keySlots = new LinkedHashSet<>();
			collectLoopMapKeySlots(expr1, keySlots);
			collectLoopMapKeySlots(expr2, keySlots);
			for (final int refSlot : keySlots) {
				if (hoistedKeyHashSlots.containsKey(refSlot)) { continue; }
				final int hashSlot = allocLocal(JvmKind.INT);
				final Label isNull = cb.newLabel();
				final Label done = cb.newLabel();
				cb.aload(refSlot);
				cb.dup();
				cb.ifnull(isNull);
				cb.invokevirtual(CD_Object, "hashCode", MTD_OBJ_HASHCODE);
				cb.goto_(done);
				cb.labelBinding(isNull);
				cb.pop();
				cb.iconst_0();
				cb.labelBinding(done);
				cb.istore(hashSlot);
				hoistedKeyHashSlots.put(refSlot, hashSlot);
				if (hoisted == null) { hoisted = new ArrayList<>(2); }
				hoisted.add(refSlot);
			}
			return hoisted;
		}

		private void unhoistLoopMapKeyHashes(final List<Integer> hoisted) {
			if (hoisted == null) return;
			for (final int refSlot : hoisted) { hoistedKeyHashSlots.remove(refSlot); }
		}

		private void collectLoopMapKeySlots(final IExpression<?> expr, final Set<Integer> out) {
			if (expr == null || jvmLocals.isEmpty()) return;
			expr.findAny(e -> {
				if (e instanceof IOperator<?> op && op.getName() != null) {
					final String n = op.getName();
					// Filter operator name before reading operands so 0-arg IOperators (e.g. ActionCallOperator)
					// are never queried for arg(0).
					if ("internal_at".equals(n) || IKeyword.AT.equals(n) || "@".equals(n)) {
						IExpression<?> keyExpr = null;
						final IExpression<?> target = op.arg(0);
						if (target != null && target.getGamlType() != null && target.getGamlType().id() == IType.MAP) {
							if ("internal_at".equals(n) && op.arg(1) instanceof IExpression.List idxList) {
								final IExpression<?>[] elems = idxList.getElements();
								if (elems != null && elems.length == 1) { keyExpr = elems[0]; }
							} else if (IKeyword.AT.equals(n) || "@".equals(n)) {
								keyExpr = op.arg(1);
							}
						}
						if (keyExpr instanceof IVarExpression<?> kve && !kve.isEach() && !isDotVarAccess(kve)
								&& kve.getCategory() == IVarExpression.Category.TEMP) {
							final LocalSlot ks = jvmLocals.get(kve.getName());
							if (ks != null && ks.fieldName == null && ks.kind == JvmKind.REF) { out.add(ks.index); }
						}
					}
				}
				return false;
			});
		}

		/** Emits {@code map[key]} using precomputed constant or loop-hoisted key hash codes for numeric values. */
		private JvmKind emitMapAt(final CodeBuilder cb, final IExpression<?> mapExpr, final IExpression<?> keyExpr,
				final JvmKind preferred) {
			final int valCtId = mapExpr.getGamlType().getContentType() != null
					? mapExpr.getGamlType().getContentType().id() : IType.NONE;
			cb.aload(SCOPE_SLOT);
			emitExprAs(cb, mapExpr, JvmKind.REF);
			emitExprAs(cb, keyExpr, JvmKind.REF);
			if ((preferred == JvmKind.DOUBLE && valCtId == IType.FLOAT)
					|| (preferred == JvmKind.INT && valCtId == IType.INT)) {
				final boolean isDouble = preferred == JvmKind.DOUBLE;
				if (isSafeCompileTimeConst(keyExpr)) {
					final Object cv = keyExpr.getConstValue();
					cb.loadConstant(cv == null ? 0 : cv.hashCode());
					if (isDouble) {
						cb.invokestatic(CD_RUNTIME, "mapAtDoubleHash", MTD_MAP_AT_DOUBLE_HASH);
						return JvmKind.DOUBLE;
					}
					cb.invokestatic(CD_RUNTIME, "mapAtIntHash", MTD_MAP_AT_INT_HASH);
					return JvmKind.INT;
				}
				if (keyExpr instanceof IVarExpression<?> kve && !kve.isEach() && !isDotVarAccess(kve)
						&& kve.getCategory() == IVarExpression.Category.TEMP) {
					final LocalSlot ks = jvmLocals.get(kve.getName());
					final Integer hashSlot = ks != null && ks.fieldName == null ? hoistedKeyHashSlots.get(ks.index) : null;
					if (hashSlot != null) {
						cb.iload(hashSlot);
						if (isDouble) {
							cb.invokestatic(CD_RUNTIME, "mapAtDoubleHash", MTD_MAP_AT_DOUBLE_HASH);
							return JvmKind.DOUBLE;
						}
						cb.invokestatic(CD_RUNTIME, "mapAtIntHash", MTD_MAP_AT_INT_HASH);
						return JvmKind.INT;
					}
				}
				if (isDouble) {
					cb.invokestatic(CD_RUNTIME, "mapAtDouble", MTD_MAP_AT_DOUBLE);
					return JvmKind.DOUBLE;
				}
				cb.invokestatic(CD_RUNTIME, "mapAtInt", MTD_MAP_AT_INT);
				return JvmKind.INT;
			}
			cb.invokestatic(CD_RUNTIME, "mapAt", MTD_MAP_AT);
			return JvmKind.REF;
		}

		private static boolean isGenericObjectSignature(final IArtefact.Operator proto) {
			final var sig = proto.getSignature();
			return sig != null && sig.size() == 2 && sig.get(0) != null && sig.get(1) != null
					&& sig.get(0).id() == IType.NONE && sig.get(1).id() == IType.NONE;
		}

		private static boolean isNilConst(final IExpression<?> expr) {
			return isSafeCompileTimeConst(expr) && expr.getConstValue() == null;
		}

		private JvmKind emitNilCheck(final CodeBuilder cb, final IExpression<?> operand, final boolean nonNull) {
			final Label trueLabel = cb.newLabel();
			final Label done = cb.newLabel();
			emitExprAs(cb, operand, JvmKind.REF);
			if (nonNull) {
				cb.ifnonnull(trueLabel);
			} else {
				cb.ifnull(trueLabel);
			}
			cb.iconst_0();
			cb.goto_(done);
			cb.labelBinding(trueLabel);
			cb.iconst_1();
			cb.labelBinding(done);
			return JvmKind.BOOL;
		}

		private JvmKind emitNumericComparison(final CodeBuilder cb, final String op, final IExpression<?> a0,
				final IExpression<?> a1, final boolean bothInt) {
			final Label trueLabel = cb.newLabel();
			final Label done = cb.newLabel();
			if (bothInt) {
				emitExprAs(cb, a0, JvmKind.INT);
				emitExprAs(cb, a1, JvmKind.INT);
				switch (op) {
					case "<" -> cb.if_icmplt(trueLabel);
					case "<=" -> cb.if_icmple(trueLabel);
					case ">" -> cb.if_icmpgt(trueLabel);
					case ">=" -> cb.if_icmpge(trueLabel);
					default -> throw new IllegalStateException(op);
				}
			} else {
				emitExprAs(cb, a0, JvmKind.DOUBLE);
				emitExprAs(cb, a1, JvmKind.DOUBLE);
				// Use dcmpg for < / <= and dcmpl for > / >= so NaN evaluates to false (Java & GAML semantics).
				switch (op) {
					case "<" -> {
						cb.dcmpg();
						cb.iflt(trueLabel);
					}
					case "<=" -> {
						cb.dcmpg();
						cb.ifle(trueLabel);
					}
					case ">" -> {
						cb.dcmpl();
						cb.ifgt(trueLabel);
					}
					case ">=" -> {
						cb.dcmpl();
						cb.ifge(trueLabel);
					}
					default -> throw new IllegalStateException(op);
				}
			}
			cb.iconst_0();
			cb.goto_(done);
			cb.labelBinding(trueLabel);
			cb.iconst_1();
			cb.labelBinding(done);
			return JvmKind.BOOL;
		}

		private JvmKind emitIntEquality(final CodeBuilder cb, final IExpression<?> a0, final IExpression<?> a1,
				final boolean invert) {
			final Label trueLabel = cb.newLabel();
			final Label done = cb.newLabel();
			emitExprAs(cb, a0, JvmKind.INT);
			emitExprAs(cb, a1, JvmKind.INT);
			if (invert) { cb.if_icmpne(trueLabel); } else { cb.if_icmpeq(trueLabel); }
			cb.iconst_0();
			cb.goto_(done);
			cb.labelBinding(trueLabel);
			cb.iconst_1();
			cb.labelBinding(done);
			return JvmKind.BOOL;
		}

		/**
		 * Prefer the selected Java overload only for certified eager registrations. All other calls retain their
		 * registered helper, including any lazy operands it evaluates itself.
		 */
		private JvmKind tryEmitDirectGetterOperator(final CodeBuilder cb, final IOperator<?> op,
				final IArtefact.Operator proto) {
			final IGamaGetter<?> helper = proto.getHelper();
			if (helper == null || proto.getSignature() == null) return null;
			final int arity = proto.getSignature().size();
			if (arity < 1 || arity > 4) return null;
			final boolean[] lazy = proto.getLazyness();

			final var method = proto.getJavaTarget(helper);
			// Operator artefacts carry their supporting Method as Java base; field artefacts carry the
			// declaring Class instead, with the certified accessor recorded through confirmFieldJavaTarget.
			final var base = proto.getJavaBase();
			if (method != null && (method.equals(base) || base instanceof Class<?>)) {
				final JvmKind linked = tryEmitJavaOperator(cb, op, method, arity, lazy);
				if (linked != null) return linked;
			}
			exprUsesScopeAgent = true;
			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, helper, CD_IGAMA_GETTER);
			cb.loadConstant(op.literalValue());
			for (int i = 0; i < arity; i++) {
				final IExpression<?> child = op.arg(i);
				if (lazy != null && i < lazy.length && lazy[i]) {
					if (child != null) { LoweringRules.precompile(child, ownerClass, modelSpecies); }
					emitLoadConst(cb, child, CD_Object);
				} else {
					emitExprAs(cb, child, JvmKind.REF);
				}
			}
			switch (arity) {
				case 1 -> cb.invokestatic(CD_RUNTIME, "callUnary", MTD_CALL_UNARY);
				case 2 -> cb.invokestatic(CD_RUNTIME, "callBinary", MTD_CALL_BINARY);
				case 3 -> cb.invokestatic(CD_RUNTIME, "callTernary", MTD_CALL_TERNARY);
				case 4 -> cb.invokestatic(CD_RUNTIME, "callQuaternary", MTD_CALL_QUATERNARY);
				default -> throw new IllegalStateException();
			}
			invalidateSlotCache();
			return JvmKind.REF;
		}

		/**
		 * Proves the receiver of an instance-method operator is reference-compatible with the method's declaring
		 * class before linking directly to it: the expression's static GAML type support class and the declaring
		 * class must be mutually assignable. Container types such as {@code GamaMatrixType} report an interface
		 * (e.g. {@code IMatrix}), so the mutual check accepts both directions and rejects only clearly
		 * unrelated types; a wrongly accepted receiver still fails through the linked handle's checkcast, whose
		 * wrapped error matches the interpreted lambda's cast failure.
		 */
		private static boolean provesReceiver(final IExpression<?> receiver, final Class<?> declaringClass) {
			final IType<?> t = receiver == null ? null : receiver.getGamlType();
			if (t == null) return false;
			try {
				final Class<?> support = t.toClass();
				return support != null
						&& (declaringClass.isAssignableFrom(support) || support.isAssignableFrom(declaringClass));
			} catch (final RuntimeException unsupported) {
				return false;
			}
		}

		private JvmKind tryEmitJavaOperator(final CodeBuilder cb, final IOperator<?> op, final Method method,
				final int arity, final boolean[] lazy) {
			// For an instance method operator the GAML signature counts the receiver first, so op.arg(0) is
			// the receiver and arity already includes it.
			final boolean instance = !Modifier.isStatic(method.getModifiers());
			final Class<?>[] params = method.getParameterTypes();
			final int offset = params.length > 0 && params[0] == IScope.class ? 1 : 0;
			final Class<?>[] inputs = new Class<?>[arity];
			final JvmKind[] argKinds = new JvmKind[arity];
			final boolean[] lazyEmit = new boolean[arity];
			for (int i = 0; i < arity; i++) {
				argKinds[i] = JvmKind.REF;
				if (lazy != null && i < lazy.length && lazy[i]) {
					// Lazy operands (IExpression Java parameters, e.g. point/is/::) are emitted as pre-compiled
					// IExpression constants, exactly as the helper fallback wraps them, and the linker matches
					// the IExpression parameter by identity. A lazy receiver (never seen in practice) or a null
					// operand stays on the fallback path, which handles both.
					if (op.arg(i) == null || (instance && i == 0)) return null;
					lazyEmit[i] = true;
					inputs[i] = IExpression.class;
					continue;
				}
				final IExpression<?> arg = op.arg(i);
				if (!(instance && i == 0)) {
					if (arg instanceof IVarExpression<?> v && !v.isEach() && !isDotVarAccess(v)
							&& v.getCategory() == IVarExpression.Category.TEMP) {
						final LocalSlot slot = jvmLocals.get(v.getName());
						if (slot != null) { argKinds[i] = slot.kind; }
					} else if (isGuaranteedNonNull(arg)) {
						// P2: propagate proven non-null primitive expressions (literals, slotted reads, arithmetic,
						// comparisons, etc.) unboxed into primitive/boxed Java operator parameters to skip boxing
						// and Cast.asInt/asFloat/asBool coercions.
						final int paramIdx = offset + (instance ? i - 1 : i);
						if (paramIdx < params.length) {
							final Class<?> param = params[paramIdx];
							final JvmKind inferred = inferExprKind(arg);
							if (inferred == JvmKind.INT && (param == int.class || param == Integer.class)) {
								argKinds[i] = JvmKind.INT;
							} else if ((inferred == JvmKind.DOUBLE || inferred == JvmKind.INT)
									&& (param == double.class || param == Double.class)) {
								argKinds[i] = JvmKind.DOUBLE;
							} else if (inferred == JvmKind.BOOL && (param == boolean.class || param == Boolean.class)) {
								argKinds[i] = JvmKind.BOOL;
							}
						}
					}
				}
				inputs[i] = switch (argKinds[i]) {
					case INT -> int.class;
					case DOUBLE -> double.class;
					case BOOL -> boolean.class;
					case REF -> Object.class;
				};
			}
			final MethodHandle target;
			if (instance) {
				// A receiver is always an object reference, whatever local kind the expression resolved to.
				argKinds[0] = JvmKind.REF;
				inputs[0] = Object.class;
				if (!provesReceiver(op.arg(0), method.getDeclaringClass())) { return null; }
				target = JavaOperatorLinker.linkInstance(method, op.literalValue(), inputs);
			} else {
				target = JavaOperatorLinker.link(method, op.literalValue(), inputs);
			}
			if (target == null) return null;
			if (offset > 0) { exprUsesScopeAgent = true; }
			emitLoadConst(cb, target, CD_METHOD_HANDLE);
			cb.aload(SCOPE_SLOT);
			for (int i = 0; i < arity; i++) {
				if (lazyEmit[i]) {
					// Same precompile-then-constant-wrap the helper fallback applies to lazy operands, so the
					// IExpression evaluates its compiled form against the same scope either way.
					LoweringRules.precompile(op.arg(i), ownerClass, modelSpecies);
					emitLoadConst(cb, op.arg(i), CD_IEXPR);
				} else {
					emitExprAs(cb, op.arg(i), argKinds[i]);
				}
			}
			cb.invokevirtual(CD_METHOD_HANDLE, "invokeExact", target.type().describeConstable().orElseThrow());
			if (offset > 0) { invalidateSlotCache(); }
			final Class<?> result = target.type().returnType();
			return result == int.class ? JvmKind.INT : result == double.class ? JvmKind.DOUBLE
					: result == boolean.class ? JvmKind.BOOL : JvmKind.REF;
		}

		/**
		 * Stage 2 completeness: native bytecode lowering for 3-arg and 4-arg {@code reduce} and {@code scan} fold
		 * operators. Keeps both {@code each} and accumulator {@code @} in unboxed JVM locals when types agree and
		 * reads raw {@code double[]}/{@code int[]} directly for primitive lists, falling back to scope sync only when
		 * a nested fallback expression reads {@code each} or {@code @} from {@link IScope}.
		 */
		private JvmKind tryEmitFoldOperator(final CodeBuilder cb, final IOperator<?> op,
				final IArtefact.Operator proto) {
			if (!isCompilableFoldOperator(op, proto)) return null;
			final boolean isScan = "scan".equals(op.getName());
			final int arity = proto.getSignature().size();
			final boolean hasInit = arity == 4;
			final String eachName = extractIteratorEachName(op);
			final IExpression<?> containerExpr = op.arg(1);
			final IExpression<?> initExpr = hasInit ? op.arg(2) : null;
			final IExpression<?> bodyExpr = op.arg(arity - 1);

			final boolean syncScopeEach = bodyNeedsScopeEach(bodyExpr, eachName, ownerClass, modelSpecies)
					|| bodyNeedsScopeEach(bodyExpr, "@", ownerClass, modelSpecies);
			if (syncScopeEach) { exprUsesScopeAgent = true; }

			// Only unbox accumulator when seed type and body type match so mixed-type folds (e.g. int seed + float
			// body) retain exact Object semantics and empty-container return types.
			final IType<?> seedType = hasInit ? initExpr.getGamlType()
					: (containerExpr.getGamlType() != null ? containerExpr.getGamlType().getContentType() : null);
			final int seedTid = seedType != null ? seedType.id() : IType.NONE;
			final int bodyTid = bodyExpr.getGamlType() != null ? bodyExpr.getGamlType().id() : IType.NONE;
			final JvmKind accKind;
			if (seedTid == IType.INT && bodyTid == IType.INT) {
				accKind = JvmKind.INT;
			} else if (seedTid == IType.FLOAT && (bodyTid == IType.FLOAT || bodyTid == IType.INT)) {
				accKind = JvmKind.DOUBLE;
			} else if (seedTid == IType.BOOL && bodyTid == IType.BOOL) {
				accKind = JvmKind.BOOL;
			} else {
				accKind = JvmKind.REF;
			}

			final int prevSimSlot = this.hoistedSimSlot;
			if (prevSimSlot < 0 && modelSpecies != null && !(ownerClass instanceof IExperimentSpecies)
					&& exprUsesGlobalSlot(bodyExpr, modelSpecies)) {
				this.hoistedSimSlot = emitHoistSimulation(cb, true);
			}
			final List<Integer> newlyHoistedHashes = hoistLoopMapKeyHashes(cb, bodyExpr, null);
			try {
				final int objSlot = allocLocal(JvmKind.REF);
				final int arrSlot = allocLocal(JvmKind.REF);
				final int listSlot = allocLocal(JvmKind.REF);
				final int iterSlot = allocLocal(JvmKind.REF);
				final int idxSlot = allocLocal(JvmKind.INT);
				final int lenSlot = allocLocal(JvmKind.INT);
				final int modeSlot = allocLocal(JvmKind.INT);
				final int elemSlot = allocLocal(JvmKind.REF);
				final LocalSlot accLocal = new LocalSlot(allocLocal(accKind), accKind);
				final int resListSlot = isScan ? allocLocal(JvmKind.REF) : -1;

				// Evaluate container first (matches eager argument evaluation order of both reduce and scan).
				cb.aload(SCOPE_SLOT);
				emitExprAs(cb, containerExpr, JvmKind.REF);
				cb.invokestatic(CD_RUNTIME, "requireContainer", MTD_REQUIRE_CONTAINER);
				cb.astore(objSlot);

				// Evaluate initial seed once outside the body's each/@ bindings (or zero-init accLocal for verifier).
				if (hasInit) {
					emitExprAs(cb, initExpr, accKind);
					storeLocal(cb, accLocal);
				} else {
					switch (accKind) {
						case INT, BOOL -> {
							cb.iconst_0();
							cb.istore(accLocal.index);
						}
						case DOUBLE -> {
							cb.dconst_0();
							cb.dstore(accLocal.index);
						}
						case REF -> {
							cb.aconst_null();
							cb.astore(accLocal.index);
						}
					}
				}

				cb.aconst_null();
				cb.astore(arrSlot);
				cb.aconst_null();
				cb.astore(listSlot);
				cb.aconst_null();
				cb.astore(iterSlot);
				cb.aconst_null();
				cb.astore(elemSlot);
				cb.iconst_0();
				cb.istore(idxSlot);
				cb.iconst_0();
				cb.istore(lenSlot);

				final Label tryList = cb.newLabel();
				final Label tryIter = cb.newLabel();
				final Label containerReady = cb.newLabel();

				// Mode 0: IPopulation / ISpecies -> IShape[]
				cb.aload(SCOPE_SLOT);
				cb.aload(objSlot);
				cb.invokestatic(CD_RUNTIME, "extractOverArray", MTD_EXTRACT_OVER_ARRAY);
				cb.dup();
				cb.astore(arrSlot);
				cb.ifnull(tryList);
				cb.aload(arrSlot);
				cb.arraylength();
				cb.istore(lenSlot);
				cb.iconst_0();
				cb.istore(modeSlot);
				cb.goto_(containerReady);

				// Mode 1: RandomAccess List
				cb.labelBinding(tryList);
				cb.aload(objSlot);
				cb.invokestatic(CD_RUNTIME, "extractRandomAccessList", MTD_EXTRACT_RA_LIST);
				cb.dup();
				cb.astore(listSlot);
				cb.ifnull(tryIter);
				cb.aload(listSlot);
				cb.invokeinterface(CD_LIST, "size", MTD_LIST_SIZE);
				cb.istore(lenSlot);
				cb.iconst_1();
				cb.istore(modeSlot);
				cb.goto_(containerReady);

				// Mode 2: General Iterable (e.g. Map values, Matrix, Graph, Set)
				cb.labelBinding(tryIter);
				cb.aload(SCOPE_SLOT);
				cb.aload(objSlot);
				cb.invokestatic(CD_RUNTIME, "toIterable", MTD_TO_ITERABLE);
				cb.invokeinterface(CD_ITERABLE, "iterator", MTD_ITERATOR);
				cb.astore(iterSlot);
				cb.loadConstant(16);
				cb.istore(lenSlot);
				cb.iconst_2();
				cb.istore(modeSlot);

				cb.labelBinding(containerReady);

				final java.util.function.Consumer<CodeBuilder> appendAccToScan = lcb -> {
					if (!isScan) return;
					lcb.aload(resListSlot);
					switch (accKind) {
						case INT -> {
							lcb.iload(accLocal.index);
							lcb.invokestatic(CD_RUNTIME, "listAddInt", MTD_LIST_ADD_INT);
						}
						case DOUBLE -> {
							lcb.dload(accLocal.index);
							lcb.invokestatic(CD_RUNTIME, "listAddDouble", MTD_LIST_ADD_DOUBLE);
						}
						case BOOL -> {
							lcb.iload(accLocal.index);
							lcb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
							lcb.invokeinterface(CD_ILIST, "add", MTD_LIST_ADD);
							lcb.pop();
						}
						case REF -> {
							lcb.aload(accLocal.index);
							lcb.invokeinterface(CD_ILIST, "add", MTD_LIST_ADD);
							lcb.pop();
						}
					}
				};

				if (isScan) {
					if (hasInit) {
						emitLoadConst(cb, initExpr.getGamlType(), CD_ITYPE);
						cb.iload(lenSlot);
						cb.iconst_1();
						cb.iadd();
						cb.invokestatic(CD_RUNTIME, "createTypedList", MTD_CREATE_TYPED_LIST);
						cb.astore(resListSlot);
						appendAccToScan.accept(cb);
					} else {
						cb.aload(objSlot);
						cb.iload(lenSlot);
						cb.invokestatic(CD_RUNTIME, "createWhereList", MTD_CREATE_WHERE_LIST);
						cb.astore(resListSlot);
					}
				}

				final int containerTypeId =
						containerExpr.getGamlType() == null ? IType.NONE : containerExpr.getGamlType().id();
				final int elemCtId = (containerTypeId == IType.LIST && containerExpr.getGamlType().getContentType() != null)
						? containerExpr.getGamlType().getContentType().id() : IType.NONE;
				final boolean canPrimElem = !syncScopeEach && containerTypeId == IType.LIST
						&& (elemCtId == IType.INT || elemCtId == IType.FLOAT);

				final java.util.function.Consumer<CodeBuilder> emitFoldLoop = loopCb -> {
					final Label loopExit = loopCb.newLabel();
					final java.util.function.Consumer<EachBinding> emitBodyStep = elemBinding -> {
						invalidateSlotCache();
						if (syncScopeEach) {
							loopCb.aload(SCOPE_SLOT);
							loopCb.loadConstant(eachName);
							loopCb.aload(elemBinding.elemSlot);
							loopCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
							loopCb.aload(SCOPE_SLOT);
							loopCb.loadConstant("@");
							loadLocal(loopCb, accLocal);
							convertKind(loopCb, accKind, JvmKind.REF);
							loopCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
						}
						eachStack.push(elemBinding);
						eachStack.push(new EachBinding("@", accLocal.index, accKind));
						try {
							emitExprAs(loopCb, bodyExpr, accKind);
							storeLocal(loopCb, accLocal);
							appendAccToScan.accept(loopCb);
						} finally {
							eachStack.pop();
							eachStack.pop();
							invalidateSlotCache();
						}
					};

					// Unboxed primitive GamaIntList / GamaFloatList fast path (zero boxing on input & accumulator).
					if (canPrimElem) {
						final boolean isIntPrim = elemCtId == IType.INT;
						final int primArrSlot = allocLocal(JvmKind.REF);
						final int primElemSlot = allocLocal(isIntPrim ? JvmKind.INT : JvmKind.DOUBLE);
						final Label notPrimList = loopCb.newLabel();
						loopCb.iload(modeSlot);
						loopCb.iconst_1();
						loopCb.if_icmpne(notPrimList);
						loopCb.aload(objSlot);
						loopCb.invokestatic(CD_RUNTIME,
								isIntPrim ? "extractPrimitiveIntArray" : "extractPrimitiveDoubleArray",
								isIntPrim ? MTD_EXTRACT_PRIM_INT_ARR : MTD_EXTRACT_PRIM_DBL_ARR);
						loopCb.dup();
						loopCb.astore(primArrSlot);
						loopCb.ifnull(notPrimList);

						if (!hasInit) {
							final Label pNonEmpty = loopCb.newLabel();
							loopCb.iload(lenSlot);
							loopCb.ifne(pNonEmpty);
							if (isScan) {
								loopCb.goto_(loopExit);
							} else {
								loopCb.aload(SCOPE_SLOT);
								loopCb.invokestatic(CD_RUNTIME, "reduceEmptyError", MTD_REDUCE_EMPTY);
								loopCb.athrow();
							}
							loopCb.labelBinding(pNonEmpty);
							loopCb.aload(primArrSlot);
							loopCb.iconst_0();
							if (isIntPrim) {
								loopCb.iaload();
								convertKind(loopCb, JvmKind.INT, accKind);
							} else {
								loopCb.daload();
								convertKind(loopCb, JvmKind.DOUBLE, accKind);
							}
							storeLocal(loopCb, accLocal);
							appendAccToScan.accept(loopCb);
							loopCb.iconst_1();
							loopCb.istore(idxSlot);
						}

						final Label pHead = loopCb.newLabel();
						loopCb.labelBinding(pHead);
						loopCb.iload(idxSlot);
						loopCb.iload(lenSlot);
						loopCb.if_icmpge(loopExit);
						loopCb.aload(primArrSlot);
						loopCb.iload(idxSlot);
						if (isIntPrim) {
							loopCb.iaload();
							loopCb.istore(primElemSlot);
						} else {
							loopCb.daload();
							loopCb.dstore(primElemSlot);
						}
						emitBodyStep.accept(
								new EachBinding(eachName, primElemSlot, isIntPrim ? JvmKind.INT : JvmKind.DOUBLE));
						loopCb.iinc(idxSlot, 1);
						loopCb.goto_(pHead);
						loopCb.labelBinding(notPrimList);
					}

					// For 3-arg reduce/scan on general containers, consume the first element as the initial seed.
					if (!hasInit) {
						final Label sMode1 = loopCb.newLabel();
						final Label sMode2 = loopCb.newLabel();
						final Label sEmpty = loopCb.newLabel();
						final Label sReady = loopCb.newLabel();

						loopCb.iload(modeSlot);
						loopCb.ifne(sMode1);
						loopCb.iload(lenSlot);
						loopCb.ifeq(sEmpty);
						loopCb.aload(arrSlot);
						loopCb.iconst_0();
						loopCb.aaload();
						loopCb.astore(elemSlot);
						loopCb.iconst_1();
						loopCb.istore(idxSlot);
						loopCb.goto_(sReady);

						loopCb.labelBinding(sMode1);
						loopCb.iload(modeSlot);
						loopCb.iconst_1();
						loopCb.if_icmpne(sMode2);
						loopCb.iload(lenSlot);
						loopCb.ifeq(sEmpty);
						loopCb.aload(listSlot);
						loopCb.iconst_0();
						loopCb.invokeinterface(CD_LIST, "get", MTD_LIST_GET);
						loopCb.astore(elemSlot);
						loopCb.iconst_1();
						loopCb.istore(idxSlot);
						loopCb.goto_(sReady);

						loopCb.labelBinding(sMode2);
						loopCb.aload(iterSlot);
						loopCb.invokeinterface(CD_ITERATOR, "hasNext", MTD_HAS_NEXT);
						loopCb.ifeq(sEmpty);
						loopCb.aload(iterSlot);
						loopCb.invokeinterface(CD_ITERATOR, "next", MTD_NEXT);
						loopCb.astore(elemSlot);
						loopCb.goto_(sReady);

						loopCb.labelBinding(sEmpty);
						if (isScan) {
							loopCb.goto_(loopExit);
						} else {
							loopCb.aload(SCOPE_SLOT);
							loopCb.invokestatic(CD_RUNTIME, "reduceEmptyError", MTD_REDUCE_EMPTY);
							loopCb.athrow();
						}

						loopCb.labelBinding(sReady);
						if (accKind == JvmKind.REF && seedType != null && seedType.id() != IType.NONE) {
							loopCb.aload(SCOPE_SLOT);
							loopCb.aload(elemSlot);
							emitLoadConst(loopCb, seedType, CD_ITYPE);
							loopCb.invokestatic(CD_RUNTIME, "coerceEach", MTD_COERCE_EACH);
						} else {
							loopCb.aload(elemSlot);
							convertKind(loopCb, JvmKind.REF, accKind);
						}
						storeLocal(loopCb, accLocal);
						appendAccToScan.accept(loopCb);
					}

					// Unified 3-mode loop for all remaining elements.
					final Label loopHead = loopCb.newLabel();
					final Label bodyStart = loopCb.newLabel();
					final Label mode1 = loopCb.newLabel();
					final Label mode2 = loopCb.newLabel();

					loopCb.labelBinding(loopHead);
					loopCb.iload(modeSlot);
					loopCb.ifne(mode1);
					loopCb.iload(idxSlot);
					loopCb.iload(lenSlot);
					loopCb.if_icmpge(loopExit);
					loopCb.aload(arrSlot);
					loopCb.iload(idxSlot);
					loopCb.aaload();
					loopCb.astore(elemSlot);
					loopCb.goto_(bodyStart);

					loopCb.labelBinding(mode1);
					loopCb.iload(modeSlot);
					loopCb.iconst_1();
					loopCb.if_icmpne(mode2);
					loopCb.iload(idxSlot);
					loopCb.iload(lenSlot);
					loopCb.if_icmpge(loopExit);
					loopCb.aload(listSlot);
					loopCb.iload(idxSlot);
					loopCb.invokeinterface(CD_LIST, "get", MTD_LIST_GET);
					loopCb.astore(elemSlot);
					loopCb.goto_(bodyStart);

					loopCb.labelBinding(mode2);
					loopCb.aload(iterSlot);
					loopCb.invokeinterface(CD_ITERATOR, "hasNext", MTD_HAS_NEXT);
					loopCb.ifeq(loopExit);
					loopCb.aload(iterSlot);
					loopCb.invokeinterface(CD_ITERATOR, "next", MTD_NEXT);
					loopCb.astore(elemSlot);

					loopCb.labelBinding(bodyStart);
					emitBodyStep.accept(new EachBinding(eachName, elemSlot, JvmKind.REF));
					loopCb.iinc(idxSlot, 1);
					loopCb.goto_(loopHead);

					loopCb.labelBinding(loopExit);
				};

				if (syncScopeEach) {
					final int prevEachSlot = allocLocal(JvmKind.REF);
					final int prevAccSlot = allocLocal(JvmKind.REF);
					final int exSlot = allocLocal(JvmKind.REF);
					cb.aload(SCOPE_SLOT);
					cb.loadConstant(eachName);
					cb.invokeinterface(CD_ISCOPE, "getEach", MTD_SCOPE_GET_EACH);
					cb.astore(prevEachSlot);
					cb.aload(SCOPE_SLOT);
					cb.loadConstant("@");
					cb.invokeinterface(CD_ISCOPE, "getEach", MTD_SCOPE_GET_EACH);
					cb.astore(prevAccSlot);
					cb.trying(emitFoldLoop::accept, catchCb -> catchCb.catchingAll(handlerCb -> {
						handlerCb.astore(exSlot);
						handlerCb.aload(SCOPE_SLOT);
						handlerCb.loadConstant("@");
						handlerCb.aload(prevAccSlot);
						handlerCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
						handlerCb.aload(SCOPE_SLOT);
						handlerCb.loadConstant(eachName);
						handlerCb.aload(prevEachSlot);
						handlerCb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
						handlerCb.aload(exSlot);
						handlerCb.athrow();
					}));
					cb.aload(SCOPE_SLOT);
					cb.loadConstant("@");
					cb.aload(prevAccSlot);
					cb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
					cb.aload(SCOPE_SLOT);
					cb.loadConstant(eachName);
					cb.aload(prevEachSlot);
					cb.invokeinterface(CD_ISCOPE, "setEach", MTD_SCOPE_SET_EACH);
				} else {
					emitFoldLoop.accept(cb);
				}
				invalidateSlotCache();

				if (isScan) {
					cb.aload(resListSlot);
					return JvmKind.REF;
				}
				loadLocal(cb, accLocal);
				return accKind;
			} finally {
				this.hoistedSimSlot = prevSimSlot;
				unhoistLoopMapKeyHashes(newlyHoistedHashes);
			}
		}

		/**
		 * Stage 6A + Stage 2 completeness: generic compilation for ANY 3-arg or 4-arg GAML or plugin iterator operator
		 * not handled by the specialized loops ({@code sort_by}, {@code group_by}, {@code index_by}, {@code as_map},
		 * {@code accumulate}, matrix {@code collect}, 4-arg plugin iterators, etc.): compiles eager operands inline in
		 * bytecode AND pre-compiles/wraps every lazy operand into JVM bytecode.
		 */
		private JvmKind tryEmitGenericIteratorOperator(final CodeBuilder cb, final IOperator<?> op,
				final IArtefact.Operator proto) {
			exprUsesScopeAgent = true;
			final IGamaGetter<?> helper = proto.getHelper();
			if (helper == null || proto.getSignature() == null) return null;
			final int arity = proto.getSignature().size();
			if (arity != 3 && arity != 4) return null;
			final boolean[] lazy = proto.getLazyness();
			if (lazy != null && lazy.length > 0 && lazy[0]) return null;
			final String eachName = extractIteratorEachName(op);
			if (eachName == null) return null;
			for (int i = 1; i < arity; i++) {
				if (op.arg(i) == null) return null;
			}

			final IExpression<?>[] compiledLazy = new IExpression<?>[arity];
			final boolean[] isLazy = new boolean[arity];
			for (int i = 1; i < arity; i++) {
				final boolean argLazy = lazy != null ? (i < lazy.length && lazy[i]) : (i == arity - 1);
				isLazy[i] = argLazy;
				if (argLazy) {
					final IExpression<?> arg = op.arg(i);
					IExpression<?> compiledArg = arg;
					if (arg instanceof IOperator<?> pairOp && "::".equals(pairOp.getName())) {
						// Operators like as_map inspect (body instanceof IOperator && "::".equals(name)) directly, so
						// preserve the pair AST node and pre-compile its key and value sub-expressions in place.
						LoweringRules.precompile(pairOp.arg(0), ownerClass, modelSpecies);
						LoweringRules.precompile(pairOp.arg(1), ownerClass, modelSpecies);
					} else if (arg.getClass().getName().startsWith("gaml.compiler.expressions.")) {
						// AbstractExpression caches ICompiledExpression in place, preserving exact AST class/interface
						// identity.
						LoweringRules.precompile(arg, ownerClass, modelSpecies);
					} else {
						final ICompiledExpression ce = compileExpression(arg, ownerClass, modelSpecies);
						if (ce != null) { compiledArg = new BytecodeRuntime.CompiledBodyExpression(arg, ce); }
					}
					compiledLazy[i] = compiledArg;
				}
			}

			cb.aload(SCOPE_SLOT);
			emitLoadConst(cb, helper, CD_IGAMA_GETTER);
			cb.loadConstant(op.literalValue());
			cb.loadConstant(eachName);
			for (int i = 1; i < arity; i++) {
				if (isLazy[i]) {
					emitLoadConst(cb, compiledLazy[i], CD_Object);
				} else {
					emitExprAs(cb, op.arg(i), JvmKind.REF);
				}
			}
			if (arity == 3) {
				cb.invokestatic(CD_RUNTIME, "callTernary", MTD_CALL_TERNARY);
			} else {
				cb.invokestatic(CD_RUNTIME, "callQuaternary", MTD_CALL_QUATERNARY);
			}
			invalidateSlotCache();
			return JvmKind.REF;
		}

		private JvmKind emitFallbackExpr(final CodeBuilder cb, final IExpression<?> expr) {
			exprUsesScopeAgent = true;
			if (expr == rootCompiledExpr) { rootExprFellBack = true; }
			emitLoadConst(cb, expr, CD_IEXPR);
			cb.aload(SCOPE_SLOT);
			cb.invokeinterface(CD_IEXPR, "value", MTD_EXPR_VALUE);
			invalidateSlotCache();
			return JvmKind.REF;
		}

		// =====================================================================
		// Local load/store & type conversions
		// =====================================================================

		private void loadLocal(final CodeBuilder cb, final LocalSlot slot) {
			if (slot.fieldName != null) {
				cb.aload(0);
				cb.getfield(outlineClassDesc, slot.fieldName, classDescFor(slot.kind));
				return;
			}
			switch (slot.kind) {
				case INT, BOOL -> cb.iload(slot.index);
				case DOUBLE -> cb.dload(slot.index);
				case REF -> cb.aload(slot.index);
			}
		}

		private void storeLocal(final CodeBuilder cb, final LocalSlot slot) {
			if (slot.fieldName != null) {
				cb.aload(0);
				if (slot.kind == JvmKind.DOUBLE) {
					cb.dup_x2();
					cb.pop();
				} else {
					cb.swap();
				}
				cb.putfield(outlineClassDesc, slot.fieldName, classDescFor(slot.kind));
				return;
			}
			switch (slot.kind) {
				case INT, BOOL -> cb.istore(slot.index);
				case DOUBLE -> cb.dstore(slot.index);
				case REF -> cb.astore(slot.index);
			}
		}

		private void convertKind(final CodeBuilder cb, final JvmKind from, final JvmKind to) {
			if (from == to) return;
			if (to == JvmKind.REF) {
				switch (from) {
					case INT -> cb.invokestatic(CD_Integer, "valueOf", MTD_BOX_INT);
					case DOUBLE -> cb.invokestatic(CD_Double, "valueOf", MTD_BOX_DOUBLE);
					case BOOL -> cb.invokestatic(CD_Boolean, "valueOf", MTD_BOX_BOOL);
					case REF -> {}
				}
				return;
			}
			if (from == JvmKind.REF) {
				unboxToKind(cb, to);
				return;
			}
			if (from == JvmKind.INT && to == JvmKind.DOUBLE) {
				cb.i2d();
				return;
			}
			if (from == JvmKind.DOUBLE && to == JvmKind.INT) {
				cb.d2i();
				return;
			}
			if (from == JvmKind.BOOL && to == JvmKind.INT) {
				// JVM booleans are already 0/1 ints on the stack
				return;
			}
			if (from == JvmKind.BOOL && to == JvmKind.DOUBLE) {
				cb.i2d();
				return;
			}
			if (from == JvmKind.INT && to == JvmKind.BOOL) {
				final Label zero = cb.newLabel();
				final Label done = cb.newLabel();
				cb.ifeq(zero);
				cb.iconst_1();
				cb.goto_(done);
				cb.labelBinding(zero);
				cb.iconst_0();
				cb.labelBinding(done);
				return;
			}
			if (from == JvmKind.DOUBLE && to == JvmKind.BOOL) {
				final Label zero = cb.newLabel();
				final Label done = cb.newLabel();
				cb.dconst_0();
				cb.dcmpl();
				cb.ifeq(zero);
				cb.iconst_1();
				cb.goto_(done);
				cb.labelBinding(zero);
				cb.iconst_0();
				cb.labelBinding(done);
			}
		}

		private void unboxToKind(final CodeBuilder cb, final JvmKind target) {
			if (target == JvmKind.REF) return;
			final int tmp = allocLocal(JvmKind.REF);
			cb.astore(tmp);
			cb.aload(SCOPE_SLOT);
			cb.aload(tmp);
			switch (target) {
				case INT -> cb.invokestatic(CD_RUNTIME, "toInt", MTD_TO_INT);
				case DOUBLE -> cb.invokestatic(CD_RUNTIME, "toDouble", MTD_TO_DOUBLE);
				case BOOL -> cb.invokestatic(CD_RUNTIME, "toBool", MTD_TO_BOOL);
				case REF -> {}
			}
		}
	}
}
