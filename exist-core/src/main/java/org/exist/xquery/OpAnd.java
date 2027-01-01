/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */
package org.exist.xquery;

import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.NodeSetHelper;
import org.exist.xquery.util.ExpressionDumper;
import org.exist.xquery.value.BooleanValue;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;

/**
 * Boolean operator "and".
 * 
 * @author <a href="mailto:wolfgang@exist-db.org">Wolfgang</a>
 */
public class OpAnd extends LogicalOp {

    public OpAnd(XQueryContext context) {
        super(context);
    }

    @Override
    public Sequence eval(final Sequence contextSequence, final Item contextItem) throws XPathException {
        if (context.getProfiler().isEnabled()) {
            startProfiling(contextSequence, contextItem);
        }
        final Sequence result;
        if (getLength() == 0) {
            result = Sequence.EMPTY_SEQUENCE;
        } else {
            result = evalOperands((contextItem == null) ? contextSequence : contextItem.toSequence());
        }
        if (context.getProfiler().isEnabled()) {
            context.getProfiler().end(this, "", result);
        }
        return result;
    }

    private void startProfiling(final Sequence contextSequence, final Item contextItem) throws XPathException {
        context.getProfiler().start(this);
        context.getProfiler().message(this, Profiler.DEPENDENCIES,
                "DEPENDENCIES", Dependency.getDependenciesName(this.getDependencies()));
        if (contextSequence != null) {
            context.getProfiler().message(this, Profiler.START_SEQUENCES, "CONTEXT SEQUENCE", contextSequence);
        }
        if (contextItem != null) {
            context.getProfiler().message(this, Profiler.START_SEQUENCES, "CONTEXT ITEM", contextItem.toSequence());
        }
    }

    private Sequence evalOperands(final Sequence contextSequence) throws XPathException {
        final boolean tryOptimize = optimize && (contextSequence == null || contextSequence.isPersistentSet());

        final Sequence input = (tryOptimize && contextSequence != null)
                ? NodeSetHelper.selfAsContext(contextSequence.toNodeSet(), getContextId())
                : contextSequence;

        final Sequence ls = getLeft().eval(input, null);
        if (tryOptimize && (ls.isPersistentSet() || ls.isEmpty())) {
            return inPredicate ? selectByBoth(ls) : andOfValues(ls, getRight().eval(input, null));
        }
        //Immediately return false if the left operand is false
        if (!ls.effectiveBooleanValue()) {
            return BooleanValue.FALSE;
        }
        return BooleanValue.valueOf(getRight().eval(input, null).effectiveBooleanValue());
    }

    /** The context nodes for which both operands of a predicate select something: the right one is asked only of the left's. */
    private Sequence selectByBoth(final Sequence ls) throws XPathException {
        final NodeSet left = ls.toNodeSet().getContextNodes(getContextId());
        if (left.isEmpty()) {
            return NodeSet.EMPTY_SET;
        }
        return getRight().eval(left, null).toNodeSet().getContextNodes(getContextId());
    }

    private static Sequence andOfValues(final Sequence ls, final Sequence rs) throws XPathException {
        return BooleanValue.valueOf(ls.effectiveBooleanValue() && rs.effectiveBooleanValue());
    }

    public void accept(ExpressionVisitor visitor) {
        visitor.visitAndExpr(this);
    }

    /* (non-Javadoc)
     * @see org.exist.xquery.PathExpr#dump(org.exist.xquery.util.ExpressionDumper)
     */
    public void dump(ExpressionDumper dumper) {
        if (getLength() == 0)
            {return;}
        getExpression(0).dump(dumper);
        for (int i = 1; i < getLength(); i++) {
            dumper.display(") and (");
            getExpression(i).dump(dumper);
        }
    }

    public String toString() {
        if (getLength() == 0)
            {return "";}
        final StringBuilder result = new StringBuilder("(");
        result.append(getExpression(0).toString());
        for (int i = 1; i < getLength(); i++) {
            result.append(") and (");
            result.append(getExpression(i).toString());
        }
        result.append(")");
        return result.toString();
    }
}
