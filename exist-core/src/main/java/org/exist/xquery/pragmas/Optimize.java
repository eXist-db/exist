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
package org.exist.xquery.pragmas;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.Namespaces;
import org.exist.collections.Collection;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.QName;
import org.exist.indexing.StructuralIndex;
import org.exist.storage.QNameRangeIndexSpec;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.*;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;

import org.jspecify.annotations.Nullable;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

public class Optimize extends AbstractPragma implements CallScopedState {
    public static final String OPTIMIZE_PRAGMA_LOCAL_NAME = "optimize";
    public static final QName OPTIMIZE_PRAGMA = new QName(OPTIMIZE_PRAGMA_LOCAL_NAME, Namespaces.EXIST_NS, "exist");

    private static final Logger LOG = LogManager.getLogger(Optimize.class);

    private boolean enabled = true;
    private final XQueryContext context;
    private Optimizable[] optimizables;
    private Expression innerExpr = null;
    private LocationStep contextStep = null;
    private VariableReference contextVar = null;
    private int contextId = Expression.NO_CONTEXT_ID;

    private NodeSet cachedContext = null;
    private int cachedTimestamp;
    private boolean cachedOptimize;

    public Optimize(@Nullable final Expression expression, final XQueryContext context, final QName pragmaName, @Nullable final String contents, final boolean explicit) throws XPathException {
        super(expression, pragmaName, contents);
        this.context = context;
        this.enabled = explicit || context.optimizationsEnabled();
        if (contents == null || contents.isEmpty()) {
            return;
        }
        final String[] param = Option.parseKeyValuePair(contents);
        if (param == null) {
            throw new XPathException((Expression) null,
                    "Invalid content found for pragma exist:optimize: " + contents);
        }
        if ("enable".equals(param[0])) {
            enabled = "yes".equals(param[1]);
        }
    }

    @Override
    public void analyze(final AnalyzeContextInfo contextInfo) throws XPathException {
        super.analyze(contextInfo);
        this.contextId = contextInfo.getContextId();
    }

    /**
     * The call in a quantified expression's satisfies clause, if the optimizer approved serving it
     * from the index. A quantified expression has no visit method, so {@code accept()} never
     * reaches that call; and the optimizer's approval matters, because it declines {@code every},
     * larger satisfies clauses and patterns that depend on the bound variable.
     */
    private static Optional<BoundSequenceOptimizable> approvedQuantifiedMatch(final Expression expression) {
        if (ExpressionUnwrap.unwrapOperand(expression) instanceof final QuantifiedExpression quantified
                && ExpressionUnwrap.unwrapOperand(quantified.getReturnExpression()) instanceof final BoundSequenceOptimizable optimizable
                && optimizable.isOptimizedOverBoundSequence()) {
            return Optional.of(optimizable);
        }
        return Optional.empty();
    }

    @Override
    public Sequence eval(Sequence contextSequence, final Item contextItem) throws XPathException {
        if (contextItem != null) {
            contextSequence = contextItem.toSequence();
        }

        boolean useCached = false;
        boolean optimize = false;
        NodeSet originalContext = null;

        // don't try to optimize in-memory node sets!
        if (contextSequence == null || contextSequence.isPersistentSet()) {
            // contextSequence will be overwritten
            originalContext = contextSequence == null ? null : contextSequence.toNodeSet();
            if (cachedContext != null && cachedContext == originalContext) {
                useCached = !originalContext.hasChanged(cachedTimestamp);
            }
            if (contextVar != null) {
                contextSequence = contextVar.eval(contextSequence, null);
            }
            // check if all Optimizable expressions signal that they can indeed optimize
            // in the current context. Every Optimizable trivially can for an empty context,
            // and pre-selecting over it leaves state that empties later evaluations (GH-7058).
            if (useCached) {
                optimize = cachedOptimize;
            } else if (optimizables != null && contextSequence != null && !contextSequence.isEmpty()) {
                for (final Optimizable optimizable : optimizables) {
                    final Sequence canBeOptimized = optimizable.canOptimizeSequence(contextSequence);
                    if (
                            canBeOptimized == null ||
                            canBeOptimized.getItemCount() != contextSequence.getItemCount()
                    ) {
                        optimize = false;
                        break;  // exit for-each loop
                    }
                    // so far so good,
                    // everything in sequence can be optimized
                    optimize = true;
                    // head to next for-loop of `optimizable`
                }
            }
        }

        if (optimize) {
            try {
                return evalPreSelected(contextSequence, originalContext);
            } finally {
                // what the pre-selection left in the expressions and the step is for this evaluation only: the expression
                // is evaluated again, perhaps over another collection, and then has to evaluate as written
                for (final Optimizable optimizable : optimizables) {
                    optimizable.clearPreSelection();
                }
                LocationStep.forgetPreloadedData(contextStep);
            }
        } else {
            if (LOG.isTraceEnabled()) {
                LOG.trace("exist:optimize: Cannot optimize expression.");
            }
            if (originalContext != null) {
                contextSequence = originalContext;
            }
            return innerExpr.eval(contextSequence, contextItem);
        }
    }

    private NodeSet selectAncestors(final Optimizable optimizable, final int current, final NodeSet selection,
            final Sequence contextSequence) throws XPathException {
        final NodeSet ancestors;
        if (selection.isEmpty()) {
            ancestors = selection;
        } else if (contextStep == null || current > 0) {
            ancestors = selection.selectAncestorDescendant(contextSequence.toNodeSet(), NodeSet.ANCESTOR,
                    true, contextId, true);
        } else {
            // NodeSelector selector;
            final long start = System.currentTimeMillis();
            // selector = new AncestorSelector(selection, contextId, true, false);
            final StructuralIndex index = context.getBroker().getStructuralIndex();
            final QName ancestorQN = contextStep.getTest().getName();
            if (optimizable.optimizeOnSelf()) {
                ancestors = index.findAncestorsByTagName(ancestorQN.getNameType(), ancestorQN, Constants.SELF_AXIS,
                        selection.getDocumentSet(), selection, contextId);
            } else {
                ancestors = index.findAncestorsByTagName(ancestorQN.getNameType(), ancestorQN,
                        optimizable.optimizeOnChild() ? Constants.PARENT_AXIS : Constants.ANCESTOR_SELF_AXIS,
                        selection.getDocumentSet(), selection, contextId);
            }
            if (LOG.isTraceEnabled()) {
                LOG.trace("Ancestor selection took {}", System.currentTimeMillis() - start);
                LOG.trace("Found: {}", ancestors.getLength());
            }
        }
        return ancestors;
    }

    private Sequence evalPreSelected(final Sequence initialContext, final NodeSet originalContext) throws XPathException {
        Sequence contextSequence = initialContext;
        cachedContext = originalContext;
        context.registerCallScopedState(this);
        cachedTimestamp = originalContext == null ? 0 : originalContext.getState();
        cachedOptimize = true;
        NodeSet result = null;
        for (int current = 0; current < optimizables.length; current++) {
            // the first is pre-selected without the context, unless it isn't a filter and the context is the nodes
            // a filter expression filters: a top-k search must look for its k in those
            final boolean useContext = current > 0 || (contextStep == null && !optimizables[current].isFilter());
            final NodeSet selection = optimizables[current].preSelect(contextSequence, useContext);
            if (LOG.isTraceEnabled()) {
                LOG.trace("exist:optimize: pre-selection: {}", selection.getLength());
            }
            // determine the set of potential ancestors for which the predicate has to
            // be re-evaluated to filter out wrong matches
            final NodeSet ancestors = selectAncestors(optimizables[current], current, selection, contextSequence);
            result = ancestors;
            contextSequence = result;
        }
        if (contextVar != null && innerExpr instanceof final FilteredExpression filteredExpr) {
            // innerExpr's source is a plain variable reference (e.g. `let $a := //SPEECH
            // return $a[ft:query(., ...)]`). VariableReference#eval ignores whatever
            // contextSequence it is passed and always returns the variable's full,
            // unfiltered value, so delegating to innerExpr.eval(result, null) here would
            // silently discard the pre-selected `result` NodeSet computed above and force
            // the predicate to be re-evaluated across the full variable value -- see
            // GH-873. Apply the predicates directly against `result` instead.
            return filteredExpr.evalOnPreselected(result, result);
        } else if (contextStep == null) {
            return innerExpr.eval(result, null);
        } else {
            contextStep.setPreloadedData(result.getDocumentSet(), result);
            if (LOG.isTraceEnabled()) {
                LOG.trace("exist:optimize: context after optimize: {}", result.getLength());
            }
            final long start = System.currentTimeMillis();
            if (originalContext != null) {
                contextSequence = originalContext.filterDocuments(result);
            } else {
                contextSequence = null;
            }
            final Sequence seq = innerExpr.eval(contextSequence, null);
            if (LOG.isTraceEnabled()) {
                LOG.trace("exist:optimize: inner expr took {}; found: {}", System.currentTimeMillis() - start, seq.getItemCount());
            }
            return seq;
        }
    }

    @Override
    public void before(final XQueryContext context, final Expression expression, final Sequence contextSequence) throws XPathException {
        if (innerExpr != null) {
            return;
        }
        innerExpr = expression;
        if (!enabled) {
            return;
        }
        innerExpr.accept(new BasicExpressionVisitor() {
            @Override
            public void visitPathExpr(final PathExpr expression) {
                for (int i = 0; i < expression.getSubExpressionCount(); i++) {
                    final Expression next = expression.getSubExpression(i);
                    next.accept(this);
                }
            }

            @Override
            public void visitLocationStep(final LocationStep locationStep) {
                @Nullable final Predicate[] predicates = locationStep.getPredicates();
                if (predicates != null) {
                    acceptBeforePosition(Arrays.asList(predicates), this);
                }
            }

            @Override
            public void visitFilteredExpr(final FilteredExpression filtered) {
                final Expression filteredExpr = filtered.getExpression();
                if (filteredExpr instanceof VariableReference reference) {
                    contextVar = reference;
                }

                acceptBeforePosition(filtered.getPredicates(), this);
            }

            @Override
            public void visit(final Expression expression) {
                super.visit(expression);
            }

            @Override
            public void visitGeneralComparison(final GeneralComparison comparison) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("exist:optimize: found optimizable: {}", comparison.getClass().getName());
                }
                addOptimizable(comparison);
            }

            @Override
            public void visitPredicate(final Predicate predicate) {
                final Expression inner = predicate.getExpression(0);
                approvedQuantifiedMatch(inner).ifPresentOrElse(optimizable -> addOptimizable(optimizable), () -> inner.accept(this));
            }

            @Override
            public void visitBuiltinFunction(final Function function) {
                if (function instanceof Optimizable optimizable) {
                    if (LOG.isTraceEnabled()) {
                        LOG.trace("exist:optimize: found optimizable function: {}", function.getClass().getName());
                    }
                    addOptimizable(optimizable);
                }
            }
        });

        contextStep = BasicExpressionVisitor.findFirstStep(innerExpr);
        if (contextStep != null && contextStep.getTest().isWildcardTest()) {
            contextStep = null;
        }
        if (LOG.isTraceEnabled()) {
            LOG.trace("exist:optimize: context step: {}", contextStep);
            LOG.trace("exist:optimize: context var: {}", contextVar);
        }
    }

    /**
     * Visits the predicates in front of the first one that may select by position, see
     * {@link Predicate#mayBecomePositional()}. A pre-selection by a later predicate would leave out items before the
     * position is counted among them (#7106).
     */
    static void acceptBeforePosition(final List<Predicate> predicates, final ExpressionVisitor visitor) {
        for (final Predicate predicate : predicates) {
            if (predicate.mayBecomePositional()) {
                return;
            }
            predicate.accept(visitor);
        }
    }

    @Override
    public void after(final XQueryContext context, @Nullable final Expression expression) throws XPathException {
    }

    private void addOptimizable(final Optimizable optimizable) {
        final int axis = optimizable.getOptimizeAxis();
        if (!(axis == Constants.CHILD_AXIS || axis == Constants.SELF_AXIS || axis == Constants.DESCENDANT_AXIS ||
                axis == Constants.DESCENDANT_SELF_AXIS || axis == Constants.ATTRIBUTE_AXIS ||
                axis == Constants.DESCENDANT_ATTRIBUTE_AXIS)) {
            // reverse axes cannot be optimized
            return;
        }

        if (optimizables == null) {
            optimizables = new Optimizable[1];
            optimizables[0] = optimizable;
            return;
        }

        Optimizable[] o = new Optimizable[optimizables.length + 1];
        System.arraycopy(optimizables, 0, o, 0, optimizables.length);
        o[optimizables.length] = optimizable;
        optimizables = o;
    }

    @Override
    public void resetState(final boolean postOptimization) {
        super.resetState(postOptimization);
        cachedContext = null;
    }

    @Override
    public void releaseCallState() {
        cachedContext = null;
    }

    /**
     * Check every collection in the context sequence for an existing range index by QName.
     *
     * @param context         current context
     * @param contextSequence context sequence
     * @param qname           QName indicating the index to check
     * @return the type of a usable index or {@link org.exist.xquery.value.Type#ITEM} if there is no common
     * index.
     */
    public static int getQNameIndexType(final XQueryContext context, @Nullable final Sequence contextSequence, @Nullable final QName qname) {
        if (contextSequence == null || qname == null) {
            return Type.ITEM;
        }

        final String enforceIndexUseValue =
                (String) context.getBroker().getConfiguration().getProperty(XQueryContext.PROPERTY_ENFORCE_INDEX_USE);
        final boolean enforceIndexUse = enforceIndexUseValue != null;
        final boolean alwaysEnforceIndexUse = enforceIndexUse && "always".equals(enforceIndexUseValue);

        int indexType = Type.ITEM;

        for (final Iterator<Collection> i = contextSequence.getCollectionIterator(); i.hasNext(); ) {
            try (final Collection collection = i.next()) {
                // always skip system collection
                if (collection.getURI().startsWith(XmldbURI.SYSTEM_COLLECTION_URI)) {
                    continue;
                }
                // load index configuration for current collection
                final QNameRangeIndexSpec config = collection.getIndexByQNameConfiguration(context.getBroker(), qname);
                if (config == null) {
                    // no index found for this collection
                    if (LOG.isTraceEnabled()) {
                        LOG.trace("Cannot optimize: collection {} does not define an index on {}",
                                collection.getURI(), qname);
                    }
                    // If enforceIndexUse is set to "always" we have to continue to check other collections
                    // for indexes. Otherwise, it is sufficient if one collection defines an index.
                    if (!enforceIndexUse || !alwaysEnforceIndexUse) {
                        return Type.ITEM;
                    }   // found a collection without index
                } else {
                    int type = config.getType();
                    if (indexType == Type.ITEM) {
                        indexType = type;
                        // If enforceIndexUse is set to "always", it is sufficient if only one collection
                        // defines an index. Just return it.
                        if (alwaysEnforceIndexUse) {
                            return indexType;
                        }
                    } else if (indexType != type) {
                        // Found an index with a bad type. cannot optimize.
                        // TODO: should this continue checking other collections?
                        if (LOG.isTraceEnabled()) {
                            LOG.trace("Cannot optimize: collection {} does not define an index with the required type {} on {}",
                                    collection.getURI(), Type.getTypeName(type), qname);
                        }
                        return Type.ITEM;   // found a collection with a different type
                    }
                }
            }
        }
        return indexType;
    }
}
