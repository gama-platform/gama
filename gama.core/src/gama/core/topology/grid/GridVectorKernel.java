/*******************************************************************************************************
 *
 * GridVectorKernel.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.core.topology.grid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RecursiveAction;

import gama.annotations.constants.IKeyword;
import gama.api.compilation.artefacts.IArtefact;
import gama.api.gaml.expressions.IExpression;
import gama.api.gaml.expressions.IOperator;
import gama.api.gaml.expressions.IVarExpression;
import gama.api.gaml.symbols.IVariable;
import gama.api.gaml.types.Cast;
import gama.api.gaml.types.IType;
import gama.api.kernel.object.AttributeLayout;
import gama.api.kernel.object.IClass;
import gama.api.kernel.species.ISpecies;
import gama.api.kernel.topology.IGrid;
import gama.api.kernel.topology.IGridColumnStorage;
import gama.api.runtime.scope.IScope;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * Explicit JDK 25 Vector API ({@link DoubleVector} / {@link VectorMask}) SIMD kernel for pure side-effect-free numeric
 * grid {@code update:} expressions and grid {@code reflex} assignments (including {@code when:} guards, {@code if} /
 * {@code if-else} branches, and ternary {@code ? :} expressions) operating over Structure-of-Arrays
 * ({@link IGridColumnStorage}) columns or {@code grid_value}.
 *
 * <p>
 * Evaluates arbitrary numeric + masked boolean expression trees using L1-cache-resident block buffers (512 doubles = 4
 * KB per temp register, 512 booleans = 512 B per mask register, zero recursion and zero {@link DoubleVector} boxing),
 * plus a single-pass zero-scratch fast path for common clamped/affine updates (e.g., pheromone evaporation
 * {@code max(0.0, road - evap)} or decay {@code road * factor} clamped to {@code [min, max]}). Automatically partitions
 * large grids ({@code count >= PARALLEL_THRESHOLD}) into vector-aligned contiguous strips across
 * {@code ForkJoinPool.commonPool()} with 100% deterministic output.
 * </p>
 */
public final class GridVectorKernel {

	private static final VectorSpecies<Double> SPECIES = DoubleVector.SPECIES_PREFERRED;
	private static final int VLEN = SPECIES.length();
	/** Block size in doubles (512 * 8B = 4 KB, fits comfortably in L1d cache and is a multiple of every VLEN). */
	private static final int BLOCK_SIZE = 512;
	/** Minimum cell count to engage multi-core strip parallelism. */
	private static final int PARALLEL_THRESHOLD = 32_768;

	// Flattened 3-address vector bytecode ops (zero recursion -> 100% C2 unboxed SIMD registers)
	private static final byte OP_LOAD_COL = 1;
	private static final byte OP_LOAD_INT_COL = 2;
	private static final byte OP_LOAD_GRIDVAL = 3;
	private static final byte OP_FILL_CONST = 4;
	private static final byte OP_FILL_SCALAR = 5;
	private static final byte OP_NEG = 6;
	private static final byte OP_ABS = 7;
	private static final byte OP_ADD_VV = 8;
	private static final byte OP_SUB_VV = 9;
	private static final byte OP_MUL_VV = 10;
	private static final byte OP_MIN_VV = 11;
	private static final byte OP_MAX_VV = 12;
	private static final byte OP_ADD_VS = 13;
	private static final byte OP_SUB_VS = 14;
	private static final byte OP_SUB_SV = 15;
	private static final byte OP_MUL_VS = 16;
	private static final byte OP_DIV_VS = 17;
	private static final byte OP_MIN_VS = 18;
	private static final byte OP_MAX_VS = 19;
	private static final byte OP_SELECT = 20; // dst = mask[argC] ? reg[argA] : reg[argB]

	// Mask (boolean) register ops (512-byte L1-resident boolean arrays + VectorMask<Double>)
	private static final byte OP_LOAD_BOOL_COL = 30;
	private static final byte OP_FILL_BOOL_CONST = 31;
	private static final byte OP_FILL_BOOL_SCALAR = 32;
	private static final byte OP_MASK_NOT = 33;
	private static final byte OP_MASK_AND = 34;
	private static final byte OP_MASK_OR = 35;
	private static final byte OP_MASK_EQ = 36;
	private static final byte OP_MASK_NE = 37;
	private static final byte OP_CMP_LT_VV = 40;
	private static final byte OP_CMP_LE_VV = 41;
	private static final byte OP_CMP_GT_VV = 42;
	private static final byte OP_CMP_GE_VV = 43;
	private static final byte OP_CMP_EQ_VV = 44;
	private static final byte OP_CMP_NE_VV = 45;
	private static final byte OP_CMP_LT_VS = 46;
	private static final byte OP_CMP_LE_VS = 47;
	private static final byte OP_CMP_GT_VS = 48;
	private static final byte OP_CMP_GE_VS = 49;
	private static final byte OP_CMP_EQ_VS = 50;
	private static final byte OP_CMP_NE_VS = 51;

	private record Instr(byte op, int dstReg, int argA, int argB, int argC, double constVal, boolean flag) {}

	/** Bound per-step arrays and hoisted scalars for lock-free execution across vector lanes and strips. */
	private static final class BoundState {
		final double[] dst;
		final double[][] readDoubleCols;
		final int[][] readIntCols;
		final boolean[][] readBoolCols;
		final double[] gridValues;
		final double[] scalars;
		final boolean[] boolScalars;
		final boolean hasMin, hasMax;
		final double minVal, maxVal;

		BoundState(final double[] dst, final double[][] readDoubleCols, final int[][] readIntCols,
				final boolean[][] readBoolCols, final double[] gridValues, final double[] scalars,
				final boolean[] boolScalars, final boolean hasMin, final double minVal, final boolean hasMax,
				final double maxVal) {
			this.dst = dst;
			this.readDoubleCols = readDoubleCols;
			this.readIntCols = readIntCols;
			this.readBoolCols = readBoolCols;
			this.gridValues = gridValues;
			this.scalars = scalars;
			this.boolScalars = boolScalars;
			this.hasMin = hasMin;
			this.minVal = minVal;
			this.hasMax = hasMax;
			this.maxVal = maxVal;
		}
	}

	private final boolean destIsGridValue;
	private final int destTypedIndex;
	private final int destBitIndex;
	private final Instr[] program;
	private final int resultReg;
	private final int writeMaskReg; // -1 for total write, >= 0 for masked partial write
	private final int numRegs;
	private final int numMaskRegs;
	private final IExpression<?>[] globalGuards;
	private final IExpression<?> minExpr;
	private final IExpression<?> maxExpr;
	private final int[] requiredReadBits;
	private final int[] readDoubleIndices;
	private final int maxReadDoubleIndex;
	private final int[] readIntIndices;
	private final int maxReadIntIndex;
	private final int[] readBoolIndices;
	private final int maxReadBoolIndex;
	private final boolean readsGridValue;
	private final IExpression<?>[] scalarExprs;
	private final boolean[] scalarMustBeNonZero;
	private final IExpression<?>[] boolScalarExprs;

	// Fast-path pattern: dst[i] = clamp(src[i] * scale + offset, lo, hi) in 1 zero-scratch SIMD pass
	private final boolean isAffineFast;
	private final boolean affineSrcIsGridVal;
	private final int affineSrcCol;
	private final boolean affineScaleIsScalar;
	private final int affineScaleScalarIdx;
	private final double affineScaleConst;
	private final boolean affineOffsetIsScalar;
	private final int affineOffsetScalarIdx;
	private final double affineOffsetSign;
	private final double affineOffsetConst;
	private final boolean affineHasExprMin;
	private final double affineExprMin;

	private GridVectorKernel(final boolean destIsGridValue, final int destTypedIndex, final int destBitIndex,
			final Instr[] program, final int resultReg, final int writeMaskReg, final int numRegs,
			final int numMaskRegs, final IExpression<?>[] globalGuards, final IExpression<?> minExpr,
			final IExpression<?> maxExpr, final int[] requiredReadBits, final int[] readDoubleIndices,
			final int maxReadDoubleIndex, final int[] readIntIndices, final int maxReadIntIndex,
			final int[] readBoolIndices, final int maxReadBoolIndex, final boolean readsGridValue,
			final IExpression<?>[] scalarExprs, final boolean[] scalarMustBeNonZero,
			final IExpression<?>[] boolScalarExprs, final boolean isAffineFast, final boolean affineSrcIsGridVal,
			final int affineSrcCol, final boolean affineScaleIsScalar, final int affineScaleScalarIdx,
			final double affineScaleConst, final boolean affineOffsetIsScalar, final int affineOffsetScalarIdx,
			final double affineOffsetSign, final double affineOffsetConst, final boolean affineHasExprMin,
			final double affineExprMin) {
		this.destIsGridValue = destIsGridValue;
		this.destTypedIndex = destTypedIndex;
		this.destBitIndex = destBitIndex;
		this.program = program;
		this.resultReg = resultReg;
		this.writeMaskReg = writeMaskReg;
		this.numRegs = numRegs;
		this.numMaskRegs = numMaskRegs;
		this.globalGuards = globalGuards;
		this.minExpr = minExpr;
		this.maxExpr = maxExpr;
		this.requiredReadBits = requiredReadBits;
		this.readDoubleIndices = readDoubleIndices;
		this.maxReadDoubleIndex = maxReadDoubleIndex;
		this.readIntIndices = readIntIndices;
		this.maxReadIntIndex = maxReadIntIndex;
		this.readBoolIndices = readBoolIndices;
		this.maxReadBoolIndex = maxReadBoolIndex;
		this.readsGridValue = readsGridValue;
		this.scalarExprs = scalarExprs;
		this.scalarMustBeNonZero = scalarMustBeNonZero;
		this.boolScalarExprs = boolScalarExprs;
		this.isAffineFast = isAffineFast;
		this.affineSrcIsGridVal = affineSrcIsGridVal;
		this.affineSrcCol = affineSrcCol;
		this.affineScaleIsScalar = affineScaleIsScalar;
		this.affineScaleScalarIdx = affineScaleScalarIdx;
		this.affineScaleConst = affineScaleConst;
		this.affineOffsetIsScalar = affineOffsetIsScalar;
		this.affineOffsetScalarIdx = affineOffsetScalarIdx;
		this.affineOffsetSign = affineOffsetSign;
		this.affineOffsetConst = affineOffsetConst;
		this.affineHasExprMin = affineHasExprMin;
		this.affineExprMin = affineExprMin;
	}

	/**
	 * Attempts to compile a grid {@code update:} variable into a SIMD {@link GridVectorKernel}. Returns {@code null}
	 * if the variable or its update/min/max expressions are not eligible for pure SIMD execution.
	 */
	public static GridVectorKernel tryBuild(final IVariable var, final ISpecies species, final IClass modelSpecies) {
		if (var == null) return null;
		final IExpression<?> updateExpr = var.getUpdateExpression();
		if (updateExpr == null) return null;
		return tryBuildAssignment(var, updateExpr, null, null, null, species, modelSpecies);
	}

	/**
	 * Attempts to compile a grid variable assignment (from {@code update:}, {@code set}, {@code if}, or
	 * {@code if-else} inside a grid {@code reflex}) into a SIMD {@link GridVectorKernel}.
	 *
	 * @param targetVar
	 *            the destination grid variable ({@code SLOT_DOUBLE} or {@code grid_value})
	 * @param valueExpr
	 *            the right-hand-side expression (or {@code then} branch expression)
	 * @param reflexGuardExpr
	 *            optional outer guard (e.g. a reflex {@code when:} expression) gating the entire assignment
	 * @param branchCondExpr
	 *            optional {@code if} condition expression (gating {@code valueExpr}, or selecting between
	 *            {@code valueExpr} and {@code elseValueExpr})
	 * @param elseValueExpr
	 *            optional {@code else} branch expression for the same {@code targetVar}; when non-null,
	 *            {@code branchCondExpr} must be non-null
	 * @return compiled kernel, or {@code null} if not eligible for pure SIMD execution
	 */
	public static GridVectorKernel tryBuildAssignment(final IVariable targetVar, final IExpression<?> valueExpr,
			final IExpression<?> reflexGuardExpr, final IExpression<?> branchCondExpr,
			final IExpression<?> elseValueExpr, final ISpecies species, final IClass modelSpecies) {
		return tryBuildAssignment(targetVar, valueExpr, reflexGuardExpr, branchCondExpr, false, elseValueExpr, species,
				modelSpecies);
	}

	/**
	 * Overload supporting an inverted {@code branchCondExpr} (for {@code else}-only statements in an {@code if-else}).
	 */
	public static GridVectorKernel tryBuildAssignment(final IVariable targetVar, final IExpression<?> valueExpr,
			final IExpression<?> reflexGuardExpr, final IExpression<?> branchCondExpr, final boolean invertBranchCond,
			final IExpression<?> elseValueExpr, final ISpecies species, final IClass modelSpecies) {
		if (targetVar == null || valueExpr == null || species == null) return null;
		if (elseValueExpr != null && (branchCondExpr == null || invertBranchCond)) return null;

		final boolean destGridVal;
		final int destTyped;
		final int destBit;
		final IExpression<?> minExpr;
		final IExpression<?> maxExpr;
		if (IKeyword.GRID_VALUE.equals(targetVar.getName()) && !targetVar.hasChangeListeners()) {
			destGridVal = true;
			destTyped = -1;
			destBit = -1;
			minExpr = targetVar.getMinExpression();
			maxExpr = targetVar.getMaxExpression();
			if ((minExpr != null && !isPureScalarExpr(minExpr, modelSpecies))
					|| (maxExpr != null && !isPureScalarExpr(maxExpr, modelSpecies)))
				return null;
		} else if (targetVar.getSlotKind() == AttributeLayout.SLOT_DOUBLE && targetVar.getSlotIndex() >= 0
				&& targetVar.getSlotBitIndex() >= 0
				&& (targetVar.isDirectSlotWritable() || targetVar.isInlineClampedSlotWritable())) {
			destGridVal = false;
			destTyped = targetVar.getSlotIndex();
			destBit = targetVar.getSlotBitIndex();
			minExpr = targetVar.isInlineClampedSlotWritable() ? targetVar.getMinExpression() : null;
			maxExpr = targetVar.isInlineClampedSlotWritable() ? targetVar.getMaxExpression() : null;
			if ((minExpr != null && !isPureScalarExpr(minExpr, modelSpecies))
					|| (maxExpr != null && !isPureScalarExpr(maxExpr, modelSpecies)))
				return null;
		} else {
			return null;
		}

		final BuildContext ctx = new BuildContext(species, modelSpecies);

		// Decompose outer reflex guard (and non-inverted branchCond when there is no else) into cell-invariant
		// global guards (evaluated once in O(1) before touching any cells) and per-cell SIMD masks.
		final List<IExpression<?>> globalGuards = new ArrayList<>();
		final List<IExpression<?>> cellWriteGuards = new ArrayList<>();
		if (reflexGuardExpr != null) {
			splitTopLevelAnd(reflexGuardExpr, modelSpecies, globalGuards, cellWriteGuards);
		}
		if (branchCondExpr != null && elseValueExpr == null && !invertBranchCond) {
			splitTopLevelAnd(branchCondExpr, modelSpecies, globalGuards, cellWriteGuards);
		}

		int writeMaskReg = -1;
		for (final IExpression<?> cg : cellWriteGuards) {
			final int mr = compileBoolExpr(cg, ctx);
			if (mr < 0) return null;
			if (writeMaskReg < 0) {
				writeMaskReg = mr;
			} else {
				final int combined = ctx.nextMaskReg++;
				ctx.instrs.add(new Instr(OP_MASK_AND, combined, writeMaskReg, mr, 0, 0.0, false));
				writeMaskReg = combined;
			}
		}
		if (branchCondExpr != null && elseValueExpr == null && invertBranchCond) {
			final int raw = compileBoolExpr(branchCondExpr, ctx);
			if (raw < 0) return null;
			final int inv = ctx.nextMaskReg++;
			ctx.instrs.add(new Instr(OP_MASK_NOT, inv, raw, 0, 0, 0.0, false));
			if (writeMaskReg < 0) {
				writeMaskReg = inv;
			} else {
				final int combined = ctx.nextMaskReg++;
				ctx.instrs.add(new Instr(OP_MASK_AND, combined, writeMaskReg, inv, 0, 0.0, false));
				writeMaskReg = combined;
			}
		}

		final int resReg;
		if (elseValueExpr != null) {
			final int condMaskReg = compileBoolExpr(branchCondExpr, ctx);
			if (condMaskReg < 0) return null;
			final CompiledVal thenVal = compileExpr(valueExpr, ctx);
			if (thenVal == null) return null;
			final CompiledVal elseVal = compileExpr(elseValueExpr, ctx);
			if (elseVal == null) return null;
			final int thenReg = materializeReg(thenVal, ctx);
			final int elseReg = materializeReg(elseVal, ctx);
			resReg = ctx.nextReg++;
			ctx.instrs.add(new Instr(OP_SELECT, resReg, thenReg, elseReg, condMaskReg, 0.0, false));
		} else {
			final CompiledVal res = compileExpr(valueExpr, ctx);
			if (res == null) return null;
			resReg = materializeReg(res, ctx);
		}

		final int[] reqBits = bitSetToArray(ctx.readBits);
		final int[] dblArr = bitSetToArray(ctx.readDoubleTyped);
		final int maxDbl = maxBit(ctx.readDoubleTyped);
		final int[] intArr = bitSetToArray(ctx.readIntTyped);
		final int maxInt = maxBit(ctx.readIntTyped);
		final int[] boolArr = bitSetToArray(ctx.readBoolTyped);
		final int maxBool = maxBit(ctx.readBoolTyped);

		final int scCount = ctx.scalarExprs.size();
		final boolean[] nonZero = new boolean[scCount];
		for (int i = 0; i < scCount; i++) { nonZero[i] = ctx.scalarNonZero.get(i); }
		final Instr[] prog = ctx.instrs.toArray(new Instr[0]);

		// Recognize the ultra-common 1-pass affine+clamp pattern (e.g., max(0.0, road - evap) or road * factor + c)
		// whenever there are no per-cell masks (globalGuards are still supported in O(1) before evalAffineFast!).
		boolean affFast = false, affSrcGv = false, affScaleSc = false, affOffSc = false, affHasMin = false;
		int affCol = -1, affScaleScIdx = -1, affOffScIdx = -1;
		double affScale = 1.0, affSign = 1.0, affOffConst = 0.0, affMin = 0.0;
		if (writeMaskReg < 0 && ctx.nextMaskReg == 0 && prog.length >= 2
				&& (prog[0].op == OP_LOAD_COL || prog[0].op == OP_LOAD_GRIDVAL)) {
			final boolean srcGv = prog[0].op == OP_LOAD_GRIDVAL;
			final int srcCol = prog[0].argA;
			if (prog.length == 2 && (prog[1].op == OP_ADD_VS || prog[1].op == OP_SUB_VS || prog[1].op == OP_MUL_VS)) {
				affFast = true;
				affSrcGv = srcGv;
				affCol = srcCol;
				if (prog[1].op == OP_MUL_VS) {
					affScaleSc = prog[1].flag;
					affScaleScIdx = prog[1].argB;
					affScale = prog[1].constVal;
				} else {
					affOffSc = prog[1].flag;
					affOffScIdx = prog[1].argB;
					affSign = prog[1].op == OP_SUB_VS ? -1.0 : 1.0;
					affOffConst = prog[1].constVal;
				}
			} else if (prog.length == 3 && (prog[1].op == OP_SUB_VS || prog[1].op == OP_ADD_VS)
					&& prog[2].op == OP_MAX_VS && !prog[2].flag) {
				affFast = true;
				affSrcGv = srcGv;
				affCol = srcCol;
				affOffSc = prog[1].flag;
				affOffScIdx = prog[1].argB;
				affSign = prog[1].op == OP_SUB_VS ? -1.0 : 1.0;
				affOffConst = prog[1].constVal;
				affHasMin = true;
				affMin = prog[2].constVal;
			} else if (prog.length == 3 && prog[1].op == OP_MUL_VS
					&& (prog[2].op == OP_ADD_VS || prog[2].op == OP_SUB_VS)) {
				affFast = true;
				affSrcGv = srcGv;
				affCol = srcCol;
				affScaleSc = prog[1].flag;
				affScaleScIdx = prog[1].argB;
				affScale = prog[1].constVal;
				affOffSc = prog[2].flag;
				affOffScIdx = prog[2].argB;
				affSign = prog[2].op == OP_SUB_VS ? -1.0 : 1.0;
				affOffConst = prog[2].constVal;
			}
		}

		return new GridVectorKernel(destGridVal, destTyped, destBit, prog, resReg, writeMaskReg, ctx.nextReg,
				ctx.nextMaskReg, globalGuards.toArray(new IExpression<?>[0]), minExpr, maxExpr, reqBits, dblArr, maxDbl,
				intArr, maxInt, boolArr, maxBool, ctx.readsGridValue, ctx.scalarExprs.toArray(new IExpression<?>[0]),
				nonZero, ctx.boolScalarExprs.toArray(new IExpression<?>[0]), affFast, affSrcGv, affCol, affScaleSc,
				affScaleScIdx, affScale, affOffSc, affOffScIdx, affSign, affOffConst, affHasMin, affMin);
	}

	/**
	 * Returns {@code true} if {@code expr} may read the column written by this kernel (conservative: returns
	 * {@code true} for any unrecognized variable/operator form so splitting across a guard is always sound).
	 */
	public boolean writesColumnReadBy(final IExpression<?> expr, final ISpecies species) {
		if (expr == null) return false;
		if (expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>)) return false;
		if (expr instanceof IVarExpression<?> ve) {
			if (ve.isEach()) return true;
			final IVarExpression.Category cat = ve.getCategory();
			if (cat == IVarExpression.Category.GLOBAL) return false;
			if (cat == IVarExpression.Category.AGENT) {
				final String name = ve.getName();
				if (IKeyword.GRID_VALUE.equals(name)) return destIsGridValue;
				if (IKeyword.INDEX.equals(name) || IKeyword.GRID_X.equals(name) || IKeyword.GRID_Y.equals(name))
					return false;
				final IVariable iv = species == null ? null : species.getVar(name);
				if (iv == null) return true;
				return !destIsGridValue && iv.getSlotKind() == AttributeLayout.SLOT_DOUBLE
						&& iv.getSlotIndex() == destTypedIndex;
			}
			return true;
		}
		if (expr instanceof IExpression.List listExpr) {
			final IExpression<?>[] elems = listExpr.getElements();
			if (elems == null) return true;
			for (final IExpression<?> e : elems) { if (writesColumnReadBy(e, species)) return true; }
			return false;
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
				&& proto.getSignature() != null) {
			final int arity = proto.getSignature().size();
			for (int i = 0; i < arity; i++) {
				if (writesColumnReadBy(op.arg(i), species)) return true;
			}
			return false;
		}
		return true;
	}

	/**
	 * Returns {@code true} if {@code expr} is a strictly pure, cell-invariant boolean expression (depends only on
	 * constants, simulation/global attributes, and pure boolean/comparison/arithmetic operators).
	 */
	public static boolean isCellInvariantBoolExpr(final IExpression<?> expr, final IClass modelSpecies) {
		if (expr == null || expr.getGamlType() == null || expr.getGamlType().id() != IType.BOOL) return false;
		return isCellInvariantExpr(expr, modelSpecies);
	}

	private static boolean isCellInvariantExpr(final IExpression<?> expr, final IClass modelSpecies) {
		if (expr == null) return false;
		if (expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>)) return true;
		if (expr instanceof IVarExpression<?> ve && !ve.isEach()) {
			if (ve.getCategory() == IVarExpression.Category.GLOBAL) {
				final String name = ve.getName();
				if (IKeyword.CYCLE.equals(name) || "time".equals(name) || IKeyword.STEP.equals(name))
					return true;
				if (modelSpecies != null) {
					final IVariable gv = modelSpecies.getVar(name);
					return gv != null && gv.getSlotKind() != AttributeLayout.SLOT_NONE;
				}
			}
			return false;
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
				&& proto.getSignature() != null) {
			final String name = op.getName();
			final int arity = proto.getSignature().size();
			final boolean pureOp = switch (arity) {
				case 1 -> "not".equals(name) || "!".equals(name) || IKeyword.MINUS.equals(name) || "abs".equals(name)
						|| "even".equals(name) || "odd".equals(name) || IKeyword.FLOAT.equals(name)
						|| IKeyword.INT.equals(name);
				case 2 -> "and".equals(name) || "&".equals(name) || "or".equals(name) || "|".equals(name)
						|| "=".equals(name) || "!=".equals(name) || "<".equals(name) || "<=".equals(name)
						|| ">".equals(name) || ">=".equals(name) || IKeyword.PLUS.equals(name)
						|| IKeyword.MINUS.equals(name) || IKeyword.MULTIPLY.equals(name) || "min".equals(name)
						|| "max".equals(name);
				default -> false;
			};
			if (!pureOp) return false;
			for (int i = 0; i < arity; i++) {
				if (!isCellInvariantExpr(op.arg(i), modelSpecies)) return false;
			}
			return true;
		}
		return false;
	}

	private static void splitTopLevelAnd(final IExpression<?> expr, final IClass modelSpecies,
			final List<IExpression<?>> globalsOut, final List<IExpression<?>> cellsOut) {
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
				&& proto.getSignature() != null && proto.getSignature().size() == 2
				&& ("and".equals(op.getName()) || "&".equals(op.getName()))) {
			splitTopLevelAnd(op.arg(0), modelSpecies, globalsOut, cellsOut);
			splitTopLevelAnd(op.arg(1), modelSpecies, globalsOut, cellsOut);
			return;
		}
		if (isCellInvariantBoolExpr(expr, modelSpecies)) {
			globalsOut.add(expr);
		} else {
			cellsOut.add(expr);
		}
	}

	/**
	 * Executes this SIMD kernel over {@code count} cells of {@code grid}/{@code soa}. Returns {@code true} if the
	 * update completed in full (including when a global guard evaluates to {@code false}), or {@code false} to fall
	 * back cleanly to the scalar loop.
	 */
	public boolean execute(final IScope scope, final IGrid grid, final IGridColumnStorage soa, final int count) {
		if (count <= 0 || grid == null || soa == null || soa.hasDeadCells()) return false;

		// Short-circuit pure global/simulation guards in O(1) before reading any body columns or scalars.
		for (final IExpression<?> g : globalGuards) {
			if (!Cast.asBool(scope, g.value(scope))) return true;
		}

		for (final int bit : requiredReadBits) {
			if (!soa.isColumnInitialized(bit)) return false;
		}
		// Partial writes (writeMaskReg >= 0) leave masked-off cells untouched, so the target column must already be
		// initialized to avoid leaving gaps or falsely marking the whole column initialized.
		if (writeMaskReg >= 0 && !destIsGridValue && !soa.isColumnInitialized(destBitIndex)) return false;

		final double[] gridValues = (destIsGridValue || readsGridValue) ? grid.getGridValue() : null;
		if ((destIsGridValue || readsGridValue) && (gridValues == null || gridValues.length < count)) return false;
		final double[] dst = destIsGridValue ? gridValues : soa.doubleCol(destTypedIndex);
		if (dst == null || dst.length < count) return false;

		final double[][] readDoubleCols = maxReadDoubleIndex >= 0 ? new double[maxReadDoubleIndex + 1][] : null;
		for (final int t : readDoubleIndices) {
			final double[] col = soa.doubleCol(t);
			if (col == null || col.length < count) return false;
			readDoubleCols[t] = col;
		}
		final int[][] readIntCols = maxReadIntIndex >= 0 ? new int[maxReadIntIndex + 1][] : null;
		for (final int t : readIntIndices) {
			final int[] col = soa.intCol(t);
			if (col == null || col.length < count) return false;
			readIntCols[t] = col;
		}
		final boolean[][] readBoolCols = maxReadBoolIndex >= 0 ? new boolean[maxReadBoolIndex + 1][] : null;
		for (final int t : readBoolIndices) {
			final boolean[] col = soa.boolCol(t);
			if (col == null || col.length < count) return false;
			readBoolCols[t] = col;
		}

		final double[] scalars = scalarExprs.length > 0 ? new double[scalarExprs.length] : null;
		for (int i = 0; i < scalarExprs.length; i++) {
			final double v = Cast.asFloat(scope, scalarExprs[i].value(scope));
			if (!Double.isFinite(v) || (scalarMustBeNonZero[i] && v == 0.0)) return false;
			scalars[i] = v;
		}
		final boolean[] boolScalars = boolScalarExprs.length > 0 ? new boolean[boolScalarExprs.length] : null;
		for (int i = 0; i < boolScalarExprs.length; i++) {
			boolScalars[i] = Cast.asBool(scope, boolScalarExprs[i].value(scope));
		}

		final boolean hasMin = minExpr != null;
		final double minVal = hasMin ? Cast.asFloat(scope, minExpr.value(scope)) : 0.0;
		if (hasMin && !Double.isFinite(minVal)) return false;
		final boolean hasMax = maxExpr != null;
		final double maxVal = hasMax ? Cast.asFloat(scope, maxExpr.value(scope)) : 0.0;
		if (hasMax && !Double.isFinite(maxVal)) return false;

		final BoundState state = new BoundState(dst, readDoubleCols, readIntCols, readBoolCols, gridValues, scalars,
				boolScalars, hasMin, minVal, hasMax, maxVal);
		if (count >= PARALLEL_THRESHOLD) {
			final int parallelism = Math.max(1, Runtime.getRuntime().availableProcessors());
			final int strips = Math.min(parallelism, Math.max(1, count / 16_384));
			if (strips > 1) {
				final int rawChunk = (count + strips - 1) / strips;
				final int chunk = Math.max(BLOCK_SIZE, ((rawChunk + VLEN - 1) / VLEN) * VLEN);
				final int actualStrips = (count + chunk - 1) / chunk;
				final StripTask[] tasks = new StripTask[actualStrips];
				for (int s = 0; s < actualStrips; s++) {
					final int from = s * chunk;
					final int to = Math.min(count, from + chunk);
					tasks[s] = new StripTask(this, state, from, to);
				}
				ForkJoinTask.invokeAll(tasks);
			} else {
				evalRange(state, 0, count);
			}
		} else {
			evalRange(state, 0, count);
		}
		if (!destIsGridValue && writeMaskReg < 0) { soa.markColumnInitialized(destBitIndex); }
		return true;
	}

	private static final class StripTask extends RecursiveAction {
		private static final long serialVersionUID = 1L;
		private final GridVectorKernel kernel;
		private final BoundState state;
		private final int from, to;

		StripTask(final GridVectorKernel kernel, final BoundState state, final int from, final int to) {
			this.kernel = kernel;
			this.state = state;
			this.from = from;
			this.to = to;
		}

		@Override
		protected void compute() {
			kernel.evalRange(state, from, to);
		}
	}

	private void evalRange(final BoundState s, final int from, final int to) {
		if (isAffineFast) {
			evalAffineFast(s, from, to);
			return;
		}
		evalBlocked(s, from, to);
	}

	/** Single-pass zero-scratch SIMD kernel for affine + clamp updates (e.g., Ant Foraging road evaporation). */
	private void evalAffineFast(final BoundState s, final int from, final int to) {
		final double[] src = affineSrcIsGridVal ? s.gridValues : s.readDoubleCols[affineSrcCol];
		final double[] dst = s.dst;
		final double scale = affineScaleIsScalar ? s.scalars[affineScaleScalarIdx] : affineScaleConst;
		final double offset = (affineOffsetIsScalar ? s.scalars[affineOffsetScalarIdx] : affineOffsetConst)
				* affineOffsetSign;
		final boolean doScale = scale != 1.0;
		final boolean doOffset = offset != 0.0;
		final boolean hasExprMin = affineHasExprMin;
		final double exprMin = affineExprMin;
		final boolean hasVarMin = s.hasMin;
		final double varMin = s.minVal;
		final boolean hasVarMax = s.hasMax;
		final double varMax = s.maxVal;

		final DoubleVector vScale = doScale ? DoubleVector.broadcast(SPECIES, scale) : null;
		final DoubleVector vOffset = doOffset ? DoubleVector.broadcast(SPECIES, offset) : null;
		final DoubleVector vExprMin = hasExprMin ? DoubleVector.broadcast(SPECIES, exprMin) : null;
		final DoubleVector vVarMin = hasVarMin ? DoubleVector.broadcast(SPECIES, varMin) : null;
		final DoubleVector vVarMax = hasVarMax ? DoubleVector.broadcast(SPECIES, varMax) : null;

		final int upper = from + SPECIES.loopBound(to - from);
		int i = from;
		for (; i < upper; i += VLEN) {
			DoubleVector v = DoubleVector.fromArray(SPECIES, src, i);
			if (doScale) { v = v.mul(vScale); }
			if (doOffset) { v = v.add(vOffset); }
			if (hasExprMin) { v = v.max(vExprMin); }
			if (hasVarMin) {
				final VectorMask<Double> nans = v.test(VectorOperators.IS_NAN);
				if (nans.anyTrue()) { v = v.blend(vVarMin, nans); }
				v = v.max(vVarMin);
			}
			if (hasVarMax) { v = v.min(vVarMax); }
			v.intoArray(dst, i);
		}
		for (; i < to; i++) {
			double val = src[i];
			if (doScale) { val *= scale; }
			if (doOffset) { val += offset; }
			if (hasExprMin) { val = Math.max(exprMin, val); }
			if (hasVarMin && (Double.isNaN(val) || val < varMin)) { val = varMin; }
			if (hasVarMax && val > varMax) { val = varMax; }
			dst[i] = val;
		}
	}

	/** General L1-cache-blocked flat vector+mask bytecode interpreter (zero recursion, zero DoubleVector boxing). */
	private void evalBlocked(final BoundState s, final int from, final int to) {
		final double[][] regs = new double[numRegs][BLOCK_SIZE];
		final boolean[][] masks = numMaskRegs > 0 ? new boolean[numMaskRegs][BLOCK_SIZE] : null;
		final double[] dst = s.dst;
		final double[] scalars = s.scalars;
		final boolean[] boolScalars = s.boolScalars;
		final boolean hasMin = s.hasMin, hasMax = s.hasMax;
		final double minVal = s.minVal, maxVal = s.maxVal;
		final DoubleVector minVec = hasMin ? DoubleVector.broadcast(SPECIES, minVal) : null;
		final DoubleVector maxVec = hasMax ? DoubleVector.broadcast(SPECIES, maxVal) : null;

		for (int base = from; base < to; base += BLOCK_SIZE) {
			final int len = Math.min(BLOCK_SIZE, to - base);
			final int vEnd = SPECIES.loopBound(len);

			for (final Instr ins : program) {
				switch (ins.op) {
					case OP_LOAD_COL -> System.arraycopy(s.readDoubleCols[ins.argA], base, regs[ins.dstReg], 0, len);
					case OP_LOAD_INT_COL -> {
						final int[] ic = s.readIntCols[ins.argA];
						final double[] out = regs[ins.dstReg];
						for (int j = 0; j < len; j++) { out[j] = ic[base + j]; }
					}
					case OP_LOAD_GRIDVAL -> System.arraycopy(s.gridValues, base, regs[ins.dstReg], 0, len);
					case OP_FILL_CONST -> Arrays.fill(regs[ins.dstReg], 0, len, ins.constVal);
					case OP_FILL_SCALAR -> Arrays.fill(regs[ins.dstReg], 0, len, scalars[ins.argA]);
					case OP_NEG -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).neg().intoArray(out, j); }
						for (; j < len; j++) { out[j] = -a[j]; }
					}
					case OP_ABS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).abs().intoArray(out, j); }
						for (; j < len; j++) { out[j] = Math.abs(a[j]); }
					}
					case OP_ADD_VV -> {
						final double[] a = regs[ins.argA], b = regs[ins.argB], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j).add(DoubleVector.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] + b[j]; }
					}
					case OP_SUB_VV -> {
						final double[] a = regs[ins.argA], b = regs[ins.argB], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j).sub(DoubleVector.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] - b[j]; }
					}
					case OP_MUL_VV -> {
						final double[] a = regs[ins.argA], b = regs[ins.argB], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j).mul(DoubleVector.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] * b[j]; }
					}
					case OP_MIN_VV -> {
						final double[] a = regs[ins.argA], b = regs[ins.argB], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j)
									.lanewise(VectorOperators.MIN, DoubleVector.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = Math.min(a[j], b[j]); }
					}
					case OP_MAX_VV -> {
						final double[] a = regs[ins.argA], b = regs[ins.argB], out = regs[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j)
									.lanewise(VectorOperators.MAX, DoubleVector.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = Math.max(a[j], b[j]); }
					}
					case OP_ADD_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).add(vb).intoArray(out, j); }
						for (; j < len; j++) { out[j] = a[j] + sv; }
					}
					case OP_SUB_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).sub(vb).intoArray(out, j); }
						for (; j < len; j++) { out[j] = a[j] - sv; }
					}
					case OP_SUB_SV -> {
						final double[] b = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) { vb.sub(DoubleVector.fromArray(SPECIES, b, j)).intoArray(out, j); }
						for (; j < len; j++) { out[j] = sv - b[j]; }
					}
					case OP_MUL_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).mul(vb).intoArray(out, j); }
						for (; j < len; j++) { out[j] = a[j] * sv; }
					}
					case OP_DIV_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) { DoubleVector.fromArray(SPECIES, a, j).div(vb).intoArray(out, j); }
						for (; j < len; j++) { out[j] = a[j] / sv; }
					}
					case OP_MIN_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j).lanewise(VectorOperators.MIN, vb).intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = Math.min(a[j], sv); }
					}
					case OP_MAX_VS -> {
						final double[] a = regs[ins.argA], out = regs[ins.dstReg];
						final double sv = ins.flag ? scalars[ins.argB] : ins.constVal;
						final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							DoubleVector.fromArray(SPECIES, a, j).lanewise(VectorOperators.MAX, vb).intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = Math.max(a[j], sv); }
					}
					case OP_SELECT -> {
						final double[] tArr = regs[ins.argA], fArr = regs[ins.argB], out = regs[ins.dstReg];
						final boolean[] mArr = masks[ins.argC];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							final VectorMask<Double> m = VectorMask.fromArray(SPECIES, mArr, j);
							DoubleVector.fromArray(SPECIES, fArr, j)
									.blend(DoubleVector.fromArray(SPECIES, tArr, j), m).intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = mArr[j] ? tArr[j] : fArr[j]; }
					}
					case OP_LOAD_BOOL_COL -> System.arraycopy(s.readBoolCols[ins.argA], base, masks[ins.dstReg], 0, len);
					case OP_FILL_BOOL_CONST -> Arrays.fill(masks[ins.dstReg], 0, len, ins.flag);
					case OP_FILL_BOOL_SCALAR -> Arrays.fill(masks[ins.dstReg], 0, len, boolScalars[ins.argA]);
					case OP_MASK_NOT -> {
						final boolean[] a = masks[ins.argA], out = masks[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							VectorMask.fromArray(SPECIES, a, j).not().intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = !a[j]; }
					}
					case OP_MASK_AND -> {
						final boolean[] a = masks[ins.argA], b = masks[ins.argB], out = masks[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							VectorMask.fromArray(SPECIES, a, j).and(VectorMask.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] & b[j]; }
					}
					case OP_MASK_OR -> {
						final boolean[] a = masks[ins.argA], b = masks[ins.argB], out = masks[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							VectorMask.fromArray(SPECIES, a, j).or(VectorMask.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] | b[j]; }
					}
					case OP_MASK_EQ -> {
						final boolean[] a = masks[ins.argA], b = masks[ins.argB], out = masks[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							VectorMask.fromArray(SPECIES, a, j).eq(VectorMask.fromArray(SPECIES, b, j))
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] == b[j]; }
					}
					case OP_MASK_NE -> {
						final boolean[] a = masks[ins.argA], b = masks[ins.argB], out = masks[ins.dstReg];
						int j = 0;
						for (; j < vEnd; j += VLEN) {
							VectorMask.fromArray(SPECIES, a, j).eq(VectorMask.fromArray(SPECIES, b, j)).not()
									.intoArray(out, j);
						}
						for (; j < len; j++) { out[j] = a[j] != b[j]; }
					}
					case OP_CMP_LT_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.LT, 0);
					case OP_CMP_LE_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.LE, 1);
					case OP_CMP_GT_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.GT, 2);
					case OP_CMP_GE_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.GE, 3);
					case OP_CMP_EQ_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.EQ, 4);
					case OP_CMP_NE_VV -> evalCmpVV(regs[ins.argA], regs[ins.argB], masks[ins.dstReg], vEnd, len,
							VectorOperators.NE, 5);
					case OP_CMP_LT_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.LT, 0);
					case OP_CMP_LE_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.LE, 1);
					case OP_CMP_GT_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.GT, 2);
					case OP_CMP_GE_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.GE, 3);
					case OP_CMP_EQ_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.EQ, 4);
					case OP_CMP_NE_VS -> evalCmpVS(regs[ins.argA], ins.flag ? scalars[ins.argB] : ins.constVal,
							masks[ins.dstReg], vEnd, len, VectorOperators.NE, 5);
					default -> throw new IllegalStateException();
				}
			}

			final double[] res = regs[resultReg];
			if (writeMaskReg < 0) {
				if (!hasMin && !hasMax) {
					System.arraycopy(res, 0, dst, base, len);
				} else {
					int j = 0;
					for (; j < vEnd; j += VLEN) {
						DoubleVector v = DoubleVector.fromArray(SPECIES, res, j);
						if (hasMin) {
							final VectorMask<Double> nans = v.test(VectorOperators.IS_NAN);
							if (nans.anyTrue()) { v = v.blend(minVec, nans); }
							v = v.max(minVec);
						}
						if (hasMax) { v = v.min(maxVec); }
						v.intoArray(dst, base + j);
					}
					for (; j < len; j++) {
						double val = res[j];
						if (hasMin && (Double.isNaN(val) || val < minVal)) { val = minVal; }
						if (hasMax && val > maxVal) { val = maxVal; }
						dst[base + j] = val;
					}
				}
			} else {
				final boolean[] wMask = masks[writeMaskReg];
				int j = 0;
				for (; j < vEnd; j += VLEN) {
					final VectorMask<Double> m = VectorMask.fromArray(SPECIES, wMask, j);
					if (!m.anyTrue()) { continue; }
					DoubleVector v = DoubleVector.fromArray(SPECIES, res, j);
					if (hasMin) {
						final VectorMask<Double> nans = v.test(VectorOperators.IS_NAN);
						if (nans.anyTrue()) { v = v.blend(minVec, nans); }
						v = v.max(minVec);
					}
					if (hasMax) { v = v.min(maxVec); }
					if (m.allTrue()) {
						v.intoArray(dst, base + j);
					} else {
						DoubleVector.fromArray(SPECIES, dst, base + j).blend(v, m).intoArray(dst, base + j);
					}
				}
				for (; j < len; j++) {
					if (!wMask[j]) { continue; }
					double val = res[j];
					if (hasMin && (Double.isNaN(val) || val < minVal)) { val = minVal; }
					if (hasMax && val > maxVal) { val = maxVal; }
					dst[base + j] = val;
				}
			}
		}
	}

	private static void evalCmpVV(final double[] a, final double[] b, final boolean[] out, final int vEnd,
			final int len, final VectorOperators.Comparison cmp, final int tailKind) {
		int j = 0;
		for (; j < vEnd; j += VLEN) {
			DoubleVector.fromArray(SPECIES, a, j).compare(cmp, DoubleVector.fromArray(SPECIES, b, j)).intoArray(out, j);
		}
		for (; j < len; j++) {
			out[j] = switch (tailKind) {
				case 0 -> a[j] < b[j];
				case 1 -> a[j] <= b[j];
				case 2 -> a[j] > b[j];
				case 3 -> a[j] >= b[j];
				case 4 -> a[j] == b[j];
				default -> a[j] != b[j];
			};
		}
	}

	private static void evalCmpVS(final double[] a, final double sv, final boolean[] out, final int vEnd,
			final int len, final VectorOperators.Comparison cmp, final int tailKind) {
		final DoubleVector vb = DoubleVector.broadcast(SPECIES, sv);
		int j = 0;
		for (; j < vEnd; j += VLEN) {
			DoubleVector.fromArray(SPECIES, a, j).compare(cmp, vb).intoArray(out, j);
		}
		for (; j < len; j++) {
			out[j] = switch (tailKind) {
				case 0 -> a[j] < sv;
				case 1 -> a[j] <= sv;
				case 2 -> a[j] > sv;
				case 3 -> a[j] >= sv;
				case 4 -> a[j] == sv;
				default -> a[j] != sv;
			};
		}
	}

	// -------------------------------------------------------------------------
	// AST -> flat vector + mask register bytecode compiler (strictly pure math)
	// -------------------------------------------------------------------------

	private record CompiledVal(boolean isReg, int reg, boolean isScalarIdx, int scalarIdx, double constVal) {}

	private static final class BuildContext {
		final ISpecies species;
		final IClass modelSpecies;
		final BitSet readBits = new BitSet();
		final BitSet readDoubleTyped = new BitSet();
		final BitSet readIntTyped = new BitSet();
		final BitSet readBoolTyped = new BitSet();
		final List<IExpression<?>> scalarExprs = new ArrayList<>();
		final List<Boolean> scalarNonZero = new ArrayList<>();
		final List<IExpression<?>> boolScalarExprs = new ArrayList<>();
		final List<Instr> instrs = new ArrayList<>();
		boolean readsGridValue;
		int nextReg;
		int nextMaskReg;

		BuildContext(final ISpecies species, final IClass modelSpecies) {
			this.species = species;
			this.modelSpecies = modelSpecies;
		}
	}

	private static int[] bitSetToArray(final BitSet bs) {
		final int[] arr = new int[bs.cardinality()];
		int idx = 0;
		for (int b = bs.nextSetBit(0); b >= 0; b = bs.nextSetBit(b + 1)) { arr[idx++] = b; }
		return arr;
	}

	private static int maxBit(final BitSet bs) {
		int max = -1;
		for (int b = bs.nextSetBit(0); b >= 0; b = bs.nextSetBit(b + 1)) { if (b > max) { max = b; } }
		return max;
	}

	private static int materializeReg(final CompiledVal v, final BuildContext ctx) {
		if (v.isReg) return v.reg;
		final int r = ctx.nextReg++;
		if (v.isScalarIdx) {
			ctx.instrs.add(new Instr(OP_FILL_SCALAR, r, v.scalarIdx, 0, 0, 0.0, true));
		} else {
			ctx.instrs.add(new Instr(OP_FILL_CONST, r, 0, 0, 0, v.constVal, false));
		}
		return r;
	}

	private static boolean isNumericType(final IExpression<?> expr) {
		if (expr == null || expr.getGamlType() == null) return false;
		final int id = expr.getGamlType().id();
		return id == IType.FLOAT || id == IType.INT;
	}

	private static boolean isBoolType(final IExpression<?> expr) {
		return expr != null && expr.getGamlType() != null && expr.getGamlType().id() == IType.BOOL;
	}

	private static boolean isPureScalarExpr(final IExpression<?> expr, final IClass modelSpecies) {
		if (!isNumericType(expr)) return false;
		if (expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>)) {
			final Object v = expr.getConstValue();
			return v instanceof Number n && Double.isFinite(n.doubleValue());
		}
		if (expr instanceof IVarExpression<?> ve && !ve.isEach()
				&& ve.getCategory() == IVarExpression.Category.GLOBAL) {
			final String name = ve.getName();
			if (IKeyword.CYCLE.equals(name) || "time".equals(name) || IKeyword.STEP.equals(name)) return true;
			if (modelSpecies != null) {
				final IVariable gv = modelSpecies.getVar(name);
				return gv != null && gv.getSlotKind() != AttributeLayout.SLOT_NONE;
			}
		}
		return false;
	}

	private static int compileBoolExpr(final IExpression<?> expr, final BuildContext ctx) {
		if (!isBoolType(expr)) return -1;
		if (expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>)) {
			final Object v = expr.getConstValue();
			if (v instanceof Boolean b) {
				final int mr = ctx.nextMaskReg++;
				ctx.instrs.add(new Instr(OP_FILL_BOOL_CONST, mr, 0, 0, 0, 0.0, b.booleanValue()));
				return mr;
			}
			return -1;
		}
		if (isCellInvariantBoolExpr(expr, ctx.modelSpecies)) {
			final int scIdx = ctx.boolScalarExprs.size();
			ctx.boolScalarExprs.add(expr);
			final int mr = ctx.nextMaskReg++;
			ctx.instrs.add(new Instr(OP_FILL_BOOL_SCALAR, mr, scIdx, 0, 0, 0.0, true));
			return mr;
		}
		if (expr instanceof IVarExpression<?> ve && !ve.isEach()
				&& ve.getCategory() == IVarExpression.Category.AGENT) {
			final IVariable ivar = ctx.species.getVar(ve.getName());
			if (ivar != null && ivar.getSlotKind() == AttributeLayout.SLOT_BOOL && ivar.getSlotIndex() >= 0
					&& ivar.getSlotBitIndex() >= 0) {
				ctx.readBoolTyped.set(ivar.getSlotIndex());
				ctx.readBits.set(ivar.getSlotBitIndex());
				final int mr = ctx.nextMaskReg++;
				ctx.instrs.add(new Instr(OP_LOAD_BOOL_COL, mr, ivar.getSlotIndex(), 0, 0, 0.0, false));
				return mr;
			}
			return -1;
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
				&& proto.getSignature() != null) {
			final int arity = proto.getSignature().size();
			final String name = op.getName();
			if (arity == 1 && ("not".equals(name) || "!".equals(name))) {
				final int inner = compileBoolExpr(op.arg(0), ctx);
				if (inner < 0) return -1;
				final int mr = ctx.nextMaskReg++;
				ctx.instrs.add(new Instr(OP_MASK_NOT, mr, inner, 0, 0, 0.0, false));
				return mr;
			}
			if (arity == 2) {
				if ("and".equals(name) || "&".equals(name) || "or".equals(name) || "|".equals(name)) {
					final int l = compileBoolExpr(op.arg(0), ctx);
					if (l < 0) return -1;
					final int r = compileBoolExpr(op.arg(1), ctx);
					if (r < 0) return -1;
					final int mr = ctx.nextMaskReg++;
					final byte code = ("and".equals(name) || "&".equals(name)) ? OP_MASK_AND : OP_MASK_OR;
					ctx.instrs.add(new Instr(code, mr, l, r, 0, 0.0, false));
					return mr;
				}
				if (("=".equals(name) || "!=".equals(name)) && isBoolType(op.arg(0)) && isBoolType(op.arg(1))) {
					final int l = compileBoolExpr(op.arg(0), ctx);
					if (l < 0) return -1;
					final int r = compileBoolExpr(op.arg(1), ctx);
					if (r < 0) return -1;
					final int mr = ctx.nextMaskReg++;
					ctx.instrs.add(new Instr("=".equals(name) ? OP_MASK_EQ : OP_MASK_NE, mr, l, r, 0, 0.0, false));
					return mr;
				}
				if (isNumericType(op.arg(0)) && isNumericType(op.arg(1))) {
					final CompiledVal l = compileExpr(op.arg(0), ctx);
					if (l == null) return -1;
					final CompiledVal r = compileExpr(op.arg(1), ctx);
					if (r == null) return -1;
					final int mr = ctx.nextMaskReg++;
					if (l.isReg && !r.isReg) {
						final byte code = cmpVsOp(name);
						if (code == 0) return -1;
						ctx.instrs.add(new Instr(code, mr, l.reg, r.scalarIdx, 0, r.constVal, r.isScalarIdx));
						return mr;
					}
					if (!l.isReg && r.isReg) {
						final byte code = cmpSvFlippedOp(name);
						if (code == 0) return -1;
						ctx.instrs.add(new Instr(code, mr, r.reg, l.scalarIdx, 0, l.constVal, l.isScalarIdx));
						return mr;
					}
					final byte code = cmpVvOp(name);
					if (code == 0) return -1;
					final int lr = materializeReg(l, ctx);
					final int rr = materializeReg(r, ctx);
					ctx.instrs.add(new Instr(code, mr, lr, rr, 0, 0.0, false));
					return mr;
				}
			}
		}
		return -1;
	}

	private static byte cmpVvOp(final String name) {
		return switch (name) {
			case "<" -> OP_CMP_LT_VV;
			case "<=" -> OP_CMP_LE_VV;
			case ">" -> OP_CMP_GT_VV;
			case ">=" -> OP_CMP_GE_VV;
			case "=" -> OP_CMP_EQ_VV;
			case "!=" -> OP_CMP_NE_VV;
			default -> 0;
		};
	}

	private static byte cmpVsOp(final String name) {
		return switch (name) {
			case "<" -> OP_CMP_LT_VS;
			case "<=" -> OP_CMP_LE_VS;
			case ">" -> OP_CMP_GT_VS;
			case ">=" -> OP_CMP_GE_VS;
			case "=" -> OP_CMP_EQ_VS;
			case "!=" -> OP_CMP_NE_VS;
			default -> 0;
		};
	}

	private static byte cmpSvFlippedOp(final String name) {
		return switch (name) {
			case "<" -> OP_CMP_GT_VS;
			case "<=" -> OP_CMP_GE_VS;
			case ">" -> OP_CMP_LT_VS;
			case ">=" -> OP_CMP_LE_VS;
			case "=" -> OP_CMP_EQ_VS;
			case "!=" -> OP_CMP_NE_VS;
			default -> 0;
		};
	}

	private static CompiledVal compileExpr(final IExpression<?> expr, final BuildContext ctx) {
		if (!isNumericType(expr)) return null;
		if (expr.isConst() && !(expr instanceof IOperator<?>) && !(expr instanceof IVarExpression<?>)) {
			final Object v = expr.getConstValue();
			if (v instanceof Number n && Double.isFinite(n.doubleValue()))
				return new CompiledVal(false, -1, false, -1, n.doubleValue());
			return null;
		}
		if (expr instanceof IVarExpression<?> ve && !ve.isEach()) {
			final IVarExpression.Category cat = ve.getCategory();
			if (cat == IVarExpression.Category.AGENT) {
				if (IKeyword.GRID_VALUE.equals(ve.getName())) {
					ctx.readsGridValue = true;
					final int r = ctx.nextReg++;
					ctx.instrs.add(new Instr(OP_LOAD_GRIDVAL, r, 0, 0, 0, 0.0, false));
					return new CompiledVal(true, r, false, -1, 0.0);
				}
				final IVariable ivar = ctx.species.getVar(ve.getName());
				if (ivar != null && ivar.getSlotIndex() >= 0 && ivar.getSlotBitIndex() >= 0) {
					if (ivar.getSlotKind() == AttributeLayout.SLOT_DOUBLE) {
						ctx.readDoubleTyped.set(ivar.getSlotIndex());
						ctx.readBits.set(ivar.getSlotBitIndex());
						final int r = ctx.nextReg++;
						ctx.instrs.add(new Instr(OP_LOAD_COL, r, ivar.getSlotIndex(), 0, 0, 0.0, false));
						return new CompiledVal(true, r, false, -1, 0.0);
					}
					if (ivar.getSlotKind() == AttributeLayout.SLOT_INT) {
						ctx.readIntTyped.set(ivar.getSlotIndex());
						ctx.readBits.set(ivar.getSlotBitIndex());
						final int r = ctx.nextReg++;
						ctx.instrs.add(new Instr(OP_LOAD_INT_COL, r, ivar.getSlotIndex(), 0, 0, 0.0, false));
						return new CompiledVal(true, r, false, -1, 0.0);
					}
				}
				return null;
			}
			if (cat == IVarExpression.Category.GLOBAL) {
				final String name = ve.getName();
				final boolean simBuiltIn =
						IKeyword.CYCLE.equals(name) || "time".equals(name) || IKeyword.STEP.equals(name);
				final IVariable gv = ctx.modelSpecies == null ? null : ctx.modelSpecies.getVar(name);
				if (simBuiltIn || (gv != null && gv.getSlotKind() != AttributeLayout.SLOT_NONE)) {
					final int scIdx = ctx.scalarExprs.size();
					ctx.scalarExprs.add(expr);
					ctx.scalarNonZero.add(Boolean.FALSE);
					return new CompiledVal(false, -1, true, scIdx, 0.0);
				}
			}
			return null;
		}
		if (expr instanceof IOperator<?> op && op.getPrototype() instanceof IArtefact.Operator proto
				&& proto.getSignature() != null) {
			final int arity = proto.getSignature().size();
			final String name = op.getName();
			if (arity == 1) {
				// Support GAML container forms min([a, b, ...]) and max([a, b, ...]) on list literals.
				if (("min".equals(name) || "max".equals(name)) && op.arg(0) instanceof IExpression.List listExpr) {
					final IExpression<?>[] elems = listExpr.getElements();
					if (elems == null || elems.length < 2) return null;
					CompiledVal acc = compileExpr(elems[0], ctx);
					if (acc == null) return null;
					for (int i = 1; i < elems.length; i++) {
						final CompiledVal next = compileExpr(elems[i], ctx);
						if (next == null) return null;
						acc = emitBinaryNum(name, acc, next, ctx);
						if (acc == null) return null;
					}
					return acc;
				}
				final CompiledVal c = compileExpr(op.arg(0), ctx);
				if (c == null) return null;
				return switch (name) {
					case IKeyword.FLOAT -> c;
					case IKeyword.MINUS -> {
						if (!c.isReg && !c.isScalarIdx) yield new CompiledVal(false, -1, false, -1, -c.constVal);
						final int reg = materializeReg(c, ctx);
						ctx.instrs.add(new Instr(OP_NEG, reg, reg, 0, 0, 0.0, false));
						yield new CompiledVal(true, reg, false, -1, 0.0);
					}
					case "abs" -> {
						if (!c.isReg && !c.isScalarIdx)
							yield new CompiledVal(false, -1, false, -1, Math.abs(c.constVal));
						final int reg = materializeReg(c, ctx);
						ctx.instrs.add(new Instr(OP_ABS, reg, reg, 0, 0, 0.0, false));
						yield new CompiledVal(true, reg, false, -1, 0.0);
					}
					default -> null;
				};
			}
			if (arity == 2) {
				if ("?".equals(name) && op.arg(1) instanceof IOperator<?> colonOp && ":".equals(colonOp.getName())) {
					final int maskReg = compileBoolExpr(op.arg(0), ctx);
					if (maskReg < 0) return null;
					final CompiledVal tv = compileExpr(colonOp.arg(0), ctx);
					if (tv == null) return null;
					final CompiledVal fv = compileExpr(colonOp.arg(1), ctx);
					if (fv == null) return null;
					final int tReg = materializeReg(tv, ctx);
					final int fReg = materializeReg(fv, ctx);
					final int outReg = ctx.nextReg++;
					ctx.instrs.add(new Instr(OP_SELECT, outReg, tReg, fReg, maskReg, 0.0, false));
					return new CompiledVal(true, outReg, false, -1, 0.0);
				}
				final CompiledVal l = compileExpr(op.arg(0), ctx);
				if (l == null) return null;
				final CompiledVal r = compileExpr(op.arg(1), ctx);
				if (r == null) return null;
				return emitBinaryNum(name, l, r, ctx);
			}
		}
		return null;
	}

	private static CompiledVal emitBinaryNum(final String name, final CompiledVal l, final CompiledVal r,
			final BuildContext ctx) {
		if (IKeyword.DIVIDE.equals(name)) {
			if (r.isReg) return null;
			if (!r.isScalarIdx) {
				if (r.constVal == 0.0) return null;
			} else {
				ctx.scalarNonZero.set(r.scalarIdx, Boolean.TRUE);
			}
			final int lr = materializeReg(l, ctx);
			ctx.instrs.add(new Instr(OP_DIV_VS, lr, lr, r.scalarIdx, 0, r.constVal, r.isScalarIdx));
			return new CompiledVal(true, lr, false, -1, 0.0);
		}
		// Vector-scalar specializations avoid broadcasting to a second full register buffer
		if (l.isReg && !r.isReg) {
			final byte opCode = switch (name) {
				case IKeyword.PLUS -> OP_ADD_VS;
				case IKeyword.MINUS -> OP_SUB_VS;
				case IKeyword.MULTIPLY -> OP_MUL_VS;
				case "min" -> OP_MIN_VS;
				case "max" -> OP_MAX_VS;
				default -> 0;
			};
			if (opCode == 0) return null;
			ctx.instrs.add(new Instr(opCode, l.reg, l.reg, r.scalarIdx, 0, r.constVal, r.isScalarIdx));
			return l;
		}
		if (!l.isReg && r.isReg) {
			final byte opCode = switch (name) {
				case IKeyword.PLUS -> OP_ADD_VS;
				case IKeyword.MINUS -> OP_SUB_SV;
				case IKeyword.MULTIPLY -> OP_MUL_VS;
				case "min" -> OP_MIN_VS;
				case "max" -> OP_MAX_VS;
				default -> 0;
			};
			if (opCode == 0) return null;
			ctx.instrs.add(new Instr(opCode, r.reg, r.reg, l.scalarIdx, 0, l.constVal, l.isScalarIdx));
			return r;
		}
		final byte opCode = switch (name) {
			case IKeyword.PLUS -> OP_ADD_VV;
			case IKeyword.MINUS -> OP_SUB_VV;
			case IKeyword.MULTIPLY -> OP_MUL_VV;
			case "min" -> OP_MIN_VV;
			case "max" -> OP_MAX_VV;
			default -> 0;
		};
		if (opCode == 0) return null;
		final int lr = materializeReg(l, ctx);
		final int rr = materializeReg(r, ctx);
		ctx.instrs.add(new Instr(opCode, lr, lr, rr, 0, 0.0, false));
		return new CompiledVal(true, lr, false, -1, 0.0);
	}

}
