/*******************************************************************************************************
 *
 * EditorsGroup.java, in gama.ui.shared.shared, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.ui.shared.parameters;

import static org.eclipse.jface.layout.GridLayoutFactory.fillDefaults;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;

/**
 * The Class EditorsGroup.
 */
public class EditorsGroup extends Composite {

	/**
	 * Instantiates a new editors group.
	 *
	 * @param parent
	 *            the parent
	 */
	public EditorsGroup(final Composite parent) {
		this(parent, SWT.NONE);
	}

	/** Cap on label width when laying out without an explicit width constraint (e.g. packed dialogs). */
	private static final int DEFAULT_MAX_LABEL_WIDTH = 300;

	/** Preferred lower bound for wrapping long labels when space allows. */
	private static final int MIN_LABEL_WIDTH = 100;

	/** Absolute minimum label width on extremely narrow containers. */
	private static final int FLOOR_LABEL_WIDTH = 40;

	/** Minimum width reserved for Column 1 (value editor composite + inner margins). */
	private static final int MIN_VALUE_WIDTH = 120;

	/** Maximum fraction of the non-toolbar width that Column 0 (labels) may occupy. */
	private static final double MAX_LABEL_RATIO = 0.50;

	/**
	 * Instantiates a new editors group.
	 *
	 * @param parent
	 *            the parent
	 * @param style
	 *            the style
	 */
	public EditorsGroup(final Composite parent, final int style) {
		super(parent, style | SWT.INHERIT_DEFAULT);
		if (parent.getLayout() instanceof GridLayout) { GridDataFactory.fillDefaults().grab(true, true).applyTo(this); }
		fillDefaults().numColumns(3).spacing(0, 0).extendedMargins(5, 5, 5, 5).equalWidth(false).applyTo(this);
		addListener(SWT.Resize, _ -> {
			final int width = getClientArea().width;
			if (updateLabelColumnWidth(width > 0 ? width : SWT.DEFAULT)) { super.layout(true, false); }
		});
		// GamaColors.setBackground(this, parent.getBackground());
		// Necessary to force SWT to "reskin" and give the right background to the composite (issue in the CSS engine)
		computeSize(SWT.DEFAULT, SWT.DEFAULT, true);
	}

	@Override
	public Point computeSize(final int wHint, final int hHint, final boolean changed) {
		final boolean updated = updateLabelColumnWidth(wHint > 0 ? wHint : SWT.DEFAULT);
		return super.computeSize(wHint, hHint, changed || updated);
	}

	@Override
	public void layout(final boolean changed, final boolean all) {
		final int width = getClientArea().width;
		final boolean updated = updateLabelColumnWidth(width > 0 ? width : SWT.DEFAULT);
		super.layout(changed || updated, all);
	}

	/** Labels in Column 0 managed for responsive wrapping. */
	private final List<EditorLabel> labels = new ArrayList<>();

	/** Toolbars in Column 2 tracked to compute remaining width for Columns 0 and 1. */
	private final List<Composite> toolbars = new ArrayList<>();

	/** Cached maximum preferred width of registered toolbars. */
	private int maxToolbarWidth;

	/** Whether {@link #maxToolbarWidth} needs to be recomputed before the next layout pass. */
	private boolean toolbarWidthDirty = true;

	/** Value labels and buttons of the editors that display a value, sized identically so that values align. */
	private final List<ValueColumn> valueColumns = new ArrayList<>();

	/** The value column of one editor. */
	private record ValueColumn(Composite owner, GridData value, GridData buttons) {}

	/** The widths shared by all the value columns of this group. */
	private int valueWidth, buttonsWidth;

	/** Registers a Column 0 label so its wrapping width adapts to the available group width. */
	void registerLabel(final EditorLabel label) {
		labels.add(label);
		label.addDisposeListener(_ -> labels.remove(label));
	}

	/** Registers a Column 2 toolbar composite so its width is reserved before sizing Column 0. */
	void registerToolbar(final Composite toolbar) {
		toolbars.add(toolbar);
		toolbarWidthDirty = true;
		toolbar.addDisposeListener(_ -> {
			toolbars.remove(toolbar);
			toolbarWidthDirty = true;
		});
	}

	/** Marks the cached toolbar column width stale after a dynamic toolbar label change. */
	void invalidateToolbarWidth() {
		toolbarWidthDirty = true;
	}

	private int getMaxToolbarWidth() {
		if (toolbarWidthDirty) {
			int width = 0;
			for (final Composite toolbar : toolbars) {
				if (!toolbar.isDisposed()) { width = Math.max(width, toolbar.computeSize(SWT.DEFAULT, SWT.DEFAULT, false).x); }
			}
			maxToolbarWidth = width;
			toolbarWidthDirty = false;
		}
		return maxToolbarWidth;
	}

	/**
	 * Caps Column 0 label {@code widthHint}s for {@code targetWidth} so labels stay readable and never collapse when
	 * Column 1 holds wide content, while wrapping cleanly on narrow views and dialogs.
	 */
	private boolean updateLabelColumnWidth(final int targetWidth) {
		if (labels.isEmpty()) return false;
		final int cap;
		if (targetWidth == SWT.DEFAULT) {
			cap = DEFAULT_MAX_LABEL_WIDTH;
		} else {
			if (!(getLayout() instanceof GridLayout gl)) return false;
			final int margins = gl.marginLeft + gl.marginRight + gl.marginWidth * 2 + gl.horizontalSpacing * 2;
			final int innerWidth = Math.max(0, targetWidth - margins);
			final int remaining = innerWidth - getMaxToolbarWidth();
			if (remaining <= MIN_VALUE_WIDTH + FLOOR_LABEL_WIDTH) {
				cap = FLOOR_LABEL_WIDTH;
			} else if (remaining < MIN_LABEL_WIDTH + MIN_VALUE_WIDTH) {
				cap = remaining - MIN_VALUE_WIDTH;
			} else {
				cap = Math.max(MIN_LABEL_WIDTH,
						Math.min((int) (remaining * MAX_LABEL_RATIO), remaining - MIN_VALUE_WIDTH));
			}
		}
		boolean changed = false;
		for (final EditorLabel label : labels) {
			if (label.isDisposed() || !(label.getLayoutData() instanceof GridData gd)) continue;
			final int naturalTotal = label.getNaturalWidth() + gd.horizontalIndent;
			// Leave widthHint as SWT.DEFAULT when the label fits on one line to avoid subpixel off-by-1 wrapping.
			final int newHint = naturalTotal > cap ? Math.max(1, cap - gd.horizontalIndent) : SWT.DEFAULT;
			if (gd.widthHint != newHint) {
				gd.widthHint = newHint;
				changed = true;
			}
		}
		return changed;
	}

	/**
	 * Registers the layout data of a value label and of its buttons, and makes all registered columns share the
	 * largest widths. Only done when editors are created, so value updates never relayout the group.
	 */
	void alignValueColumn(final Composite owner, final GridData value, final int valueHint, final GridData buttons,
			final int buttonsHint) {
		final ValueColumn column = new ValueColumn(owner, value, buttons);
		valueColumns.add(column);
		owner.addDisposeListener(e -> valueColumns.remove(column));
		final boolean grown = valueHint > valueWidth || buttonsHint > buttonsWidth;
		valueWidth = Math.max(valueWidth, valueHint);
		buttonsWidth = Math.max(buttonsWidth, buttonsHint);
		if (grown) { toolbarWidthDirty = true; }
		for (final ValueColumn c : valueColumns) {
			c.value.widthHint = valueWidth;
			c.buttons.widthHint = buttonsWidth;
			if (grown && c.owner != owner && !c.owner.isDisposed()) { c.owner.requestLayout(); }
		}
	}

}
