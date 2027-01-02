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

import org.exist.dom.QName;
import org.exist.dom.persistent.ContextItem;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.ExtArrayNodeSet;
import org.exist.dom.persistent.NodeProxy;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.VirtualNodeSet;
import org.exist.numbering.NodeId;
import org.exist.xquery.util.ExpressionDumper;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceIterator;
import org.exist.xquery.value.Type;
import org.exist.xquery.value.ValueSequence;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Implements a where clause inside a FLWOR expressions.
 *
 * @author wolf
 */
public class WhereClause extends AbstractFLWORClause implements Operands {

    protected Expression whereExpr;
    protected boolean fastTrack = false;

    public WhereClause(XQueryContext context, Expression whereExpr) {
        super(context);
        this.whereExpr = whereExpr;
    }

    @Override
    public ClauseType getType() {
        return ClauseType.WHERE;
    }

    public Expression getWhereExpr() {
        return whereExpr;
    }

    @Override
    public void analyze(AnalyzeContextInfo contextInfo) throws XPathException {
        contextInfo.setParent(this);
        AnalyzeContextInfo newContextInfo = new AnalyzeContextInfo(contextInfo);
        newContextInfo.setFlags(contextInfo.getFlags() | IN_PREDICATE | IN_WHERE_CLAUSE);
        newContextInfo.setContextId(getExpressionId());
        whereExpr.analyze(newContextInfo);

        newContextInfo = new AnalyzeContextInfo(contextInfo);
        newContextInfo.addFlag(SINGLE_STEP_EXECUTION);
        returnExpr.analyze(newContextInfo);
    }

    @Override
    public Sequence preEval(Sequence in) throws XPathException {
        if (in != null && Type.subTypeOf(in.getItemType(), Type.NODE) &&
                in.isPersistentSet() &&
                !Dependency.dependsOn(whereExpr, Dependency.CONTEXT_ITEM) &&
                //We might not be sure of the return type at this level
                Type.subTypeOf(whereExpr.returnsType(), Type.ITEM) &&
                canEvalInSingleStep()) {
            if (!in.isCached()) {
                BindingExpression.setContext(getExpressionId(), in);
            }
            try {
                final Sequence seq = in.isEmpty() ? in : whereExpr.eval(in, null);
                //But *now*, we are ;-)
                if (Type.subTypeOf(whereExpr.returnsType(), Type.NODE)) {
                    final NodeSet nodes = seq.toNodeSet();
                    // if the where expression returns a node set, check the context
                    // node of each node in the set
                    final NodeSet contextSet = in.toNodeSet();
                    final boolean contextIsVirtual = contextSet instanceof VirtualNodeSet;
                    final NodeSet result = new ExtArrayNodeSet();
                    DocumentImpl lastDoc = null;

                    for (final NodeProxy current : nodes) {
                        int sizeHint = Constants.NO_SIZE_HINT;
                        if (lastDoc == null || current.getOwnerDocument() != lastDoc) {
                            lastDoc = current.getOwnerDocument();
                            sizeHint = nodes.getSizeHint(lastDoc);
                        }
                        ContextItem context = current.getContext();
                        if (context == null) {
                            throw new XPathException(this, "Internal evaluation error: context node is missing for node " +
                                    current.getNodeId() + "!");
                        }
                        //				LOG.debug(current.debugContext());
                        while (context != null) {
                            //TODO : Is this the context we want ? Not sure... would have prefered the LetExpr.
                            if (context.getContextId() == whereExpr.getContextId()) {
                                final NodeProxy contextNode = context.getNode();
                                if (contextIsVirtual || contextSet.contains(contextNode)) {
                                    // the context node is the caller's: the result is a copy of it with the matches
                                    result.add(contextNode.withMatchesOf(current), sizeHint);
                                }
                            }
                            context = context.getNextDirect();
                        }
                    }
                    fastTrack = true;
                    return result;
                }
            } finally {
                if (!in.isCached()) {
                    BindingExpression.clearContext(getExpressionId(), in);
                }
            }
        }
        return super.preEval(in);
    }

    /**
     * Determines if the where expression can be evaluated in a single step for the
     * whole input sequence of the outer "for" clause, instead of once per item.
     *
     * For the single step evaluation, the variable of the outer "for" clause is bound
     * to the whole input sequence, and the result of the where expression is mapped back
     * to the input items via the context of its nodes. This is only correct if the where
     * expression navigates from that variable; if the variable is used as a value, e.g.
     * as a comparison key in a predicate, the where expression would see all input items
     * at once instead of just the current one. Variables bound by clauses between the
     * outer "for" clause and this where clause do not have a value yet at all.
     *
     * See https://github.com/eXist-db/exist/issues/2204
     *
     * @return true if the where expression may be evaluated in a single step.
     */
    private boolean canEvalInSingleStep() {
        final Set<QName> unboundVars = new HashSet<>();
        FLWORClause clause = getPreviousClause();
        while (clause != null) {
            if (clause instanceof ForExpr forExpr) {
                if (forExpr.getPositionalVariable() != null) {
                    unboundVars.add(forExpr.getPositionalVariable());
                }
                if (forExpr.isOuterFor()) {
                    return onlyNavigatesFrom(whereExpr, forExpr.getVariable(), unboundVars, true, true);
                }
                unboundVars.add(forExpr.getVariable());
            } else if (clause instanceof LetExpr letExpr) {
                unboundVars.add(letExpr.getVariable());
            } else if (!(clause instanceof WhereClause)) {
                // other clauses may rebind variables
                return false;
            }
            clause = clause.getPreviousClause();
        }
        return false;
    }

    /**
     * Checks that the variable is only referenced in navigating positions of the expression,
     * and that no step navigates from the focus of the FLWOR expression.
     *
     * In the single step evaluation, the where expression is evaluated with the whole input
     * sequence as context, so a step whose context would be the focus of the FLWOR expression,
     * e.g. {@code t} in {@code where t = 'y'} or in {@code where $x/t = t}, would navigate from
     * the input items instead.
     *
     * Unknown expressions are rejected, so that the single step evaluation is only used
     * when it is known to be correct.
     *
     * @param expr the expression to check.
     * @param var the name of the variable bound to the whole input sequence.
     * @param unboundVars the names of variables which must not be referenced at all.
     * @param navigating true if expr is in a position from which the result is navigated.
     * @param inFocus true if the context of expr is the focus of the FLWOR expression, i.e. it is
     *     neither in a predicate nor a step after the first one of a path.
     *
     * @return true if the variable is only referenced in navigating positions, and no step
     *     navigates from the focus.
     */
    private static boolean onlyNavigatesFrom(final Expression expr, final QName var, final Set<QName> unboundVars,
            final boolean navigating, final boolean inFocus) {
        if (expr instanceof VariableReference ref) {
            if (ref.getName().equals(var)) {
                return navigating;
            }
            return !unboundVars.contains(ref.getName());

        } else if (expr instanceof LiteralValue) {
            return true;

        } else if (expr instanceof LocationStep step) {
            // a step in the focus navigates from the focus, not from the variable
            return !inFocus && allOnlyNavigateFrom(step.getPredicates(), var, unboundVars);

        } else if (expr instanceof Predicate) {
            // the context of a predicate is the items it filters
            for (int i = 0; i < expr.getSubExpressionCount(); i++) {
                if (!onlyNavigatesFrom(expr.getSubExpression(i), var, unboundVars, false, false)) {
                    return false;
                }
            }
            return true;

        } else if (expr instanceof SequenceConstructor) {
            for (int i = 0; i < expr.getSubExpressionCount(); i++) {
                if (!onlyNavigatesFrom(expr.getSubExpression(i), var, unboundVars, false, inFocus)) {
                    return false;
                }
            }
            return true;

        } else if (expr instanceof InternalFunctionCall functionCall) {
            return onlyNavigatesFrom(functionCall.getFunction(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof GeneralComparison comparison) {
            // the comparison selects nodes from its left operand
            return onlyNavigatesFrom(comparison.getLeft(), var, unboundVars, navigating, inFocus)
                    && onlyNavigatesFrom(comparison.getRight(), var, unboundVars, false, inFocus);

        } else if (expr instanceof LogicalOp logicalOp) {
            return onlyNavigatesFrom(logicalOp.getLeft(), var, unboundVars, navigating, inFocus)
                    && onlyNavigatesFrom(logicalOp.getRight(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof BinaryOp binaryOp) {
            return onlyNavigatesFrom(binaryOp.getLeft(), var, unboundVars, false, inFocus)
                    && onlyNavigatesFrom(binaryOp.getRight(), var, unboundVars, false, inFocus);

        } else if (expr instanceof Function function) {
            // the result of a function is not mapped back to the input items
            for (int i = 0; i < function.getArgumentCount(); i++) {
                if (!onlyNavigatesFrom(function.getArgument(i), var, unboundVars, false, inFocus)) {
                    return false;
                }
            }
            return true;

        } else if (expr instanceof FilteredExpression filtered) {
            // the result of a filter expression is not mapped back to the input items
            return onlyNavigatesFrom(filtered.getExpression(), var, unboundVars, false, inFocus)
                    && allOnlyNavigateFrom(filtered.getPredicates().toArray(new Predicate[0]), var, unboundVars);

        } else if (expr instanceof DebuggableExpression debuggable) {
            return onlyNavigatesFrom(debuggable.getFirst(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof ExtensionExpression extension) {
            return onlyNavigatesFrom(extension.getExpression(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof Atomize atomize) {
            return onlyNavigatesFrom(atomize.getExpression(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof DynamicCardinalityCheck check) {
            return onlyNavigatesFrom(check.getExpression(), var, unboundVars, navigating, inFocus);

        } else if (expr instanceof DynamicTypeCheck || expr instanceof UntypedValueCheck) {
            return onlyNavigatesFrom(expr.getSubExpression(0), var, unboundVars, navigating, inFocus);

        } else if (expr.getClass() == PathExpr.class) {
            // the steps after the first one navigate from the result of the first one
            for (int i = 0; i < expr.getSubExpressionCount(); i++) {
                if (!onlyNavigatesFrom(expr.getSubExpression(i), var, unboundVars, navigating && i == 0, inFocus && i == 0)) {
                    return false;
                }
            }
            return true;
        }

        return false;
    }

    private static boolean allOnlyNavigateFrom(@Nullable final Predicate[] predicates, final QName var, final Set<QName> unboundVars) {
        if (predicates != null) {
            for (final Predicate predicate : predicates) {
                if (!onlyNavigatesFrom(predicate, var, unboundVars, false, false)) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public Sequence eval(Sequence contextSequence, Item contextItem) throws XPathException {
        final List<NodeSet> carriers = new ArrayList<>();
        // a where clause doesn't change the focus: its expression and the return clause share the FLWOR's
        final boolean passesWhere = applyWhereExpression(contextSequence, contextItem, carriers);
        if (passesWhere) {
            @Nullable final LocalVariable tupleVariable = tupleVariableForCarriers(carriers);
            if (tupleVariable != null) {
                final Sequence value = tupleVariable.getValue();
                final Sequence withMatches = withMatchesOfCarriers(value, carriers);
                if (withMatches != value) {
                    // the tuple's nodes are the caller's: the return clause sees copies of them with the matches
                    tupleVariable.setValue(withMatches);
                    try {
                        return returnExpr.eval(contextSequence, contextItem);
                    } finally {
                        tupleVariable.setValue(value);
                    }
                }
            }
            return returnExpr.eval(contextSequence, contextItem);
        }
        return Sequence.EMPTY_SEQUENCE;
    }

    @Override
    public Sequence postEval(Sequence seq) throws XPathException {
        fastTrack = false;
        if (returnExpr instanceof FLWORClause flworClause) {
            seq = flworClause.postEval(seq);
        }
        return super.postEval(seq);
    }

    private boolean applyWhereExpression(@Nullable final Sequence contextSequence, @Nullable final Item contextItem,
            final List<NodeSet> carriers) throws XPathException {
        if (fastTrack) {
            return true;
        }

        final Expression unwrappedWhereExpr = unwrapBooleanExpression(whereExpr);
        if (unwrappedWhereExpr instanceof OpAnd opAnd) {
            return evalExpressionWithCarriers(opAnd, contextSequence, contextItem, carriers);
        }

        final Sequence innerSeq = whereExpr.eval(contextSequence, contextItem);
        captureCarrierFromSequence(whereExpr, innerSeq, carriers);
        return innerSeq.effectiveBooleanValue();
    }

    private boolean evalExpressionWithCarriers(final Expression expr, @Nullable final Sequence contextSequence,
            @Nullable final Item contextItem, final List<NodeSet> carriers) throws XPathException {
        final Expression unwrappedExpr = unwrapBooleanExpression(expr);
        if (unwrappedExpr instanceof OpAnd opAnd) {
            if (!evalExpressionWithCarriers(opAnd.getLeft(), contextSequence, contextItem, carriers)) {
                return false;
            }
            return evalExpressionWithCarriers(opAnd.getRight(), contextSequence, contextItem, carriers);
        }

        final Sequence seq = expr.eval(contextSequence, contextItem);
        captureCarrierFromSequence(expr, seq, carriers);
        return seq.effectiveBooleanValue();
    }

    private void captureCarrierFromSequence(final Expression expr, final Sequence seq, final List<NodeSet> carriers) throws XPathException {
        if (seq.isEmpty() || !seq.isPersistentSet() || !Type.subTypeOf(seq.getItemType(), Type.NODE)) {
            return;
        }
        final Expression unwrappedExpr = unwrapBooleanExpression(expr);
        if (!Type.subTypeOf(unwrappedExpr.returnsType(), Type.NODE) ||
                Dependency.dependsOn(unwrappedExpr, Dependency.CONTEXT_ITEM)) {
            return;
        }

        carriers.add(seq.toNodeSet());
    }

    /**
     * @return the variable of the current tuple whose nodes the where expression's node results may have found matches
     * on, or null if there is none
     */
    private @Nullable LocalVariable tupleVariableForCarriers(final List<NodeSet> carriers) {
        if (fastTrack || carriers.isEmpty()) {
            return null;
        }

        LocalVariable startVar = getStartVariable();
        if (startVar == null) {
            final FLWORClause prev = getPreviousClause();
            if (prev != null) {
                // In some wrapped FLWOR shapes (e.g. XQSuite + debug wrappers), the
                // tuple variable is attached to the previous clause, not this where.
                startVar = prev.getStartVariable();
            }
        }
        if (startVar == null) {
            return null;
        }
        final Sequence tupleSeq = startVar.getValue();
        if (tupleSeq == null || tupleSeq.isEmpty() || !tupleSeq.isPersistentSet() ||
                !Type.subTypeOf(tupleSeq.getItemType(), Type.NODE)) {
            return null;
        }
        return startVar;
    }

    /**
     * The tuple's value with each node the carriers found matches on replaced by a copy of it with those matches: a
     * carrier node's context chain names the tuple node it was found from.
     *
     * @param value the tuple variable's value
     * @param carriers the where expression's node results
     * @return {@code value} itself if no node gets matches, otherwise the new value in the same order
     */
    private static Sequence withMatchesOfCarriers(final Sequence value, final List<NodeSet> carriers)
            throws XPathException {
        final Map<Integer, Map<NodeId, List<NodeProxy>>> carriersByContextNode = carriersByContextNode(carriers);
        if (carriersByContextNode.isEmpty()) {
            return value;
        }
        final ValueSequence result = new ValueSequence(value.getItemCount());
        boolean changed = false;
        for (final SequenceIterator i = value.iterate(); i.hasNext(); ) {
            final Item item = i.nextItem();
            if (!(item instanceof NodeProxy node)) {
                result.add(item);
                continue;
            }
            NodeProxy withMatches = node;
            final Map<NodeId, List<NodeProxy>> inDocument = carriersByContextNode.get(node.getOwnerDocument().getDocId());
            final List<NodeProxy> found = inDocument == null ? null : inDocument.get(node.getNodeId());
            if (found != null) {
                for (final NodeProxy carrier : found) {
                    withMatches = withMatches.withMatchesOf(carrier);
                }
                changed = true;
            }
            result.add(withMatches);
        }
        if (!changed) {
            return value;
        }
        return value instanceof NodeProxy ? result.itemAt(0).toSequence() : result;
    }

    /**
     * @param carriers the where expression's node results
     * @return those that have matches, by document id and the id of each node of their context chains
     */
    private static Map<Integer, Map<NodeId, List<NodeProxy>>> carriersByContextNode(final List<NodeSet> carriers) {
        final Map<Integer, Map<NodeId, List<NodeProxy>>> byContextNode = new HashMap<>();
        for (final NodeSet carrier : carriers) {
            for (final NodeProxy current : carrier) {
                if (current.getMatches() == null) {
                    continue;
                }
                for (ContextItem context = current.getContext(); context != null; context = context.getNextDirect()) {
                    final NodeProxy contextNode = context.getNode();
                    byContextNode.computeIfAbsent(contextNode.getOwnerDocument().getDocId(), docId -> new TreeMap<>())
                            .computeIfAbsent(contextNode.getNodeId(), nodeId -> new ArrayList<>(1))
                            .add(current);
                }
            }
        }
        return byContextNode;
    }

    private static Expression unwrapBooleanExpression(final Expression expr) {
        Expression current = expr;
        boolean changed = true;
        while (changed) {
            changed = false;
            if (current instanceof DebuggableExpression debugExpr) {
                current = debugExpr.getFirst();
                changed = true;
            }
            if (current instanceof PathExpr pathExpr && pathExpr.getSubExpressionCount() == 1) {
                current = pathExpr.getSubExpression(0);
                changed = true;
            }
        }
        return current;
    }

    @Override
    public void accept(final ExpressionVisitor visitor) {
        visitor.visitWhereClause(this);
    }

    @Override
    public void dump(ExpressionDumper dumper) {
        dumper.display("where", whereExpr.getLine());
        dumper.startIndent();
        whereExpr.dump(dumper);
        dumper.endIndent().nl();
    }

    @Override
    public void forEachOperand(final Consumer<Expression> action) {
        Operands.each(action, whereExpr);
    }

    @Override
    public void resetState(boolean postOptimization) {
        super.resetState(postOptimization);
        whereExpr.resetState(postOptimization);
        returnExpr.resetState(postOptimization);
    }

    @Override
    public Set<QName> getTupleStreamVariables() {
        final Set<QName> vars = new HashSet<>();

        final LocalVariable startVar = getStartVariable();
        if (startVar != null) {
            vars.add(startVar.getQName());
        }

        return vars;
    }

    /**
     * Also what the where expression depends on, e.g. {@code where $x = .}.
     */
    @Override
    public int getDependencies() {
        return super.getDependencies() | whereExpr.getDependencies();
    }
}
