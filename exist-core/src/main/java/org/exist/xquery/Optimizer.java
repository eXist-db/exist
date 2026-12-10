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
import org.exist.storage.DBBroker;
import org.exist.xquery.functions.array.ArrayConstructor;
import org.exist.xquery.pragmas.Optimize;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.xquery.util.ExpressionDumper;

import javax.annotation.Nullable;
import java.util.*;

import static org.apache.commons.lang3.ArrayUtils.isNotEmpty;

/**
 * Analyzes the query and marks optimizable expressions for the query engine.
 * This class just searches for potentially optimizable expressions in the query tree and
 * encloses those expressions with an (#exist:optimize#) pragma. The real optimization
 * work is not done by this class but by the pragma (see {@link org.exist.xquery.pragmas.Optimize}).
 * The pragma may also decide that the optimization is not applicable and just execute
 * the expression without any optimization.
 *
 * The optimizer is enabled by default ({@link XQueryContext#enableOptimizer} defaults to {@code true}
 * and the bundled conf.xml ships with {@code enable-query-rewriting="yes"}). To disable it globally,
 * change the attribute in conf.xml:
 *
 *  &lt;xquery enable-java-binding="no" enable-query-rewriting="no"&gt;...
 *
 * To enable/disable the optimizer for a single query, use an option:
 *
 * <pre>declare option exist:optimize "enable=yes|no";</pre>
 *
 */
public class Optimizer extends DefaultExpressionVisitor {

    private static final Logger LOG = LogManager.getLogger(Optimizer.class);

    private final XQueryContext context;
    private final List<QueryRewriter> rewriters;
    private final FindOptimizable findOptimizable = new FindOptimizable();

    private int predicates = 0;

    private boolean hasOptimized = false;

    public Optimizer(final XQueryContext context) {
        this.context = context;
        final DBBroker broker = context.getBroker();
        this.rewriters = broker != null ? broker.getIndexController().getQueryRewriters(context) : Collections.emptyList();
    }

    public boolean hasOptimized() {
        return hasOptimized;
    }

    @Override
    public void visitLocationStep(final LocationStep locationStep) {
        super.visitLocationStep(locationStep);

        // check query rewriters if they want to rewrite the location step
        Pragma optimizePragma = null;
        try {  // Keep try-catch out of loop
            for (final QueryRewriter rewriter : rewriters) {
                optimizePragma = rewriter.rewriteLocationStep(locationStep);
                if (optimizePragma != null) {
                    // expression was rewritten: return
                    hasOptimized = true;
                    break;
                }
            }
        } catch (final XPathException e) {
            LOG.warn("Exception called while rewriting location step: {}", e.getMessage(), e);
        }

        @Nullable final Predicate[] preds = locationStep.getPredicates();
        final boolean optimize = shouldWrapWithOptimizePragma(preds);

        final Expression parent = locationStep.getParentExpression();

        if (optimize) {
            // we found at least one Optimizable. Rewrite the whole expression and
            // enclose it in an (#exist:optimize#) pragma.
            if (!(parent instanceof final RewritableExpression path)) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("Parent expression of step is not a PathExpr: {}", parent);
                }
                return;
            }

            hasOptimized = true;

            try {
                // Create the pragma
                final ExtensionExpression extension = new ExtensionExpression(context);
                if (optimizePragma != null) {
                    extension.addPragma(optimizePragma);
                }
                extension.addPragma(new Optimize(extension, context, Optimize.OPTIMIZE_PRAGMA, null, false));
                extension.setExpression(locationStep);

                // Replace the old expression with the pragma
                path.replace(locationStep, extension);

                if (LOG.isTraceEnabled()) {
                    LOG.trace("Rewritten expression: {}", ExpressionDumper.dump(parent));
                }
            } catch (final XPathException e) {
                LOG.warn("Failed to optimize expression: {}: {}", locationStep, e.getMessage(), e);
            }
        } else if (optimizePragma != null) {
            final ExtensionExpression extension = new ExtensionExpression(context);
            extension.addPragma(optimizePragma);
            extension.setExpression(locationStep);

            // Replace the old expression with the pragma
            final RewritableExpression path = (RewritableExpression) parent;
            path.replace(locationStep, extension);
        }
    }

    /**
     * Two related rewrites for parenthesised step expressions. The parser
     * produces a wrapping PathExpr for any parenthesised step expression
     * without outer predicates. At runtime the engine treats such wrapped
     * steps as generic expressions and materialises the descendant axis
     * instead of dispatching by qname through the structural index -- a
     * ~50x slowdown at scale, since the generic path walks every descendant
     * node while an indexed step looks the qname up directly.
     *
     * <p>Case A -- {@code //(name)} -> {@code //name}: the wrapping PathExpr
     * contains a single LocationStep; lift it out.
     *
     * <p>Case B -- {@code outer//(A | B [| C ...])} ->
     * {@code outer//A | outer//B [| outer//C ...]}: the wrapping PathExpr
     * contains a single Union (a tree of Unions for n-ary cases). Distribute
     * the outer path over each branch so each branch dispatches through the
     * structural index by qname. Equivalent to the manual user-land rewrite
     * applications have to do today.
     *
     * <p>The wrapping PathExpr by definition has no predicates of its own
     * (predicates would have produced a FilteredExpression, handled by
     * visitFilteredExpr) so both rewrites are semantics-preserving.
     *
     * <p>Case B safety guards (see method body):
     * <ul>
     *   <li><em>predicates == 0</em>: a Union built here doesn't propagate
     *       the enclosing predicate's contextId through its branches, so the
     *       per-step candidate-to-result mapping is lost and the predicate
     *       engine throws "context is missing for node" (see
     *       {@code Predicate.selectByNodeSet}).</li>
     *   <li><em>{@link #hasOnlyLocationStepSuffix}</em>: distribution moves
     *       suffix steps INTO each branch. A non-node-returning suffix like
     *       {@code /string()} would fail the surrounding Union's
     *       operand-must-be-a-node-sequence invariant.</li>
     *   <li><em>{@link #isDistributableUnion}</em>: every leaf branch must
     *       consist only of step-like node expressions (see
     *       {@link #isStepLikeNodeExpr}).</li>
     * </ul>
     *
     * <p>Note: super.visitPathExpr has already descended into the wrapping
     * PathExpr's children before this loop runs. {@link #visitLocationStep}
     * may have wrapped predicate-bearing LocationSteps inside union branches
     * in {@code ExtensionExpression(#exist:optimize#)} pragmas. Branch
     * recognition therefore accepts both raw LocationSteps and those
     * pragma-wrapped steps; the wrapper preserves node-yielding semantics
     * so distribution remains safe.
     */
    @Override
    public void visitPathExpr(final PathExpr pathExpr) {
        // Case B runs BEFORE super.visitPathExpr descends. If we let super
        // run first, visitLocationStep would wrap each branch's predicated
        // LocationStep in an ExtensionExpression(#exist:optimize#) pragma at
        // its current parent (the parens-PathExpr) before distribution.
        // After distribution, the pragma stays on each branch's step but it
        // was set up against the parens-context, where the contextSequence
        // at eval time is huge (every descendant of the outer prefix). The
        // pragma's preSelect+findAncestors path then can't preselect
        // efficiently and falls through to a generic node-by-node filter --
        // the same ~9s slowdown the rewrite is meant to avoid. Distributing
        // first, then descending, lets visitLocationStep wrap each branch's
        // step at the BRANCH-PathExpr parent, matching the runtime profile
        // of the hand-written outer//A | outer//B | outer//C ...
        boolean rewroteAny = true;
        while (rewroteAny) {
            rewroteAny = false;
            for (int i = 0; i < pathExpr.getLength(); i++) {
                final Expression step = pathExpr.getExpression(i);
                if (step.getClass() != PathExpr.class || !(step instanceof final PathExpr inner)
                        || inner.getLength() != 1) {
                    continue;
                }
                final Expression innerStep = inner.getExpression(0);
                if (innerStep instanceof final Union innerUnion
                        && predicates == 0
                        && hasOnlyLocationStepSuffix(pathExpr, i)
                        && isDistributableUnion(innerUnion)) {
                    final Union distributed = distributeOverUnion(pathExpr, i, innerUnion);
                    distributed.setLocation(inner.getLine(), inner.getColumn());
                    pathExpr.replaceAllSteps(distributed);
                    hasOptimized = true;
                    rewroteAny = true;
                    break;
                }
            }
        }

        super.visitPathExpr(pathExpr);

        // Case A is safe to apply post-descent: the single-LocationStep
        // parens unwrap doesn't move pragma wrappers across parent boundaries.
        rewroteAny = true;
        while (rewroteAny) {
            rewroteAny = false;
            for (int i = 0; i < pathExpr.getLength(); i++) {
                final Expression step = pathExpr.getExpression(i);
                // Exact-class check: many PathExpr subclasses (UnaryExpr,
                // BinaryOp, OpNumeric, EnclosedExpr, LogicalOp, RangeExpression, ...)
                // are semantically loaded and must never be unwrapped. Only
                // the parser's generic parens-wrapper has class == PathExpr.class.
                if (step.getClass() != PathExpr.class || !(step instanceof final PathExpr inner)
                        || inner.getLength() != 1) {
                    continue;
                }
                final Expression innerStep = inner.getExpression(0);
                if (innerStep instanceof final LocationStep innerLocationStep) {
                    pathExpr.replace(inner, innerLocationStep);
                    innerLocationStep.setParent(pathExpr);
                    hasOptimized = true;
                    visitLocationStep(innerLocationStep);
                    rewroteAny = true;
                    break;
                }
            }
        }
    }

    /**
     * Check that every step after {@code unionStepIndex} in {@code outer} is
     * a LocationStep. After distribution those suffix steps land at the end
     * of each new branch, and the surrounding Union requires each branch to
     * yield a node sequence. LocationSteps preserve nodes; function-call or
     * filter steps generally don't.
     */
    private boolean hasOnlyLocationStepSuffix(final PathExpr outer, final int unionStepIndex) {
        for (int j = unionStepIndex + 1; j < outer.getLength(); j++) {
            if (!isStepLikeNodeExpr(outer.getExpression(j))) {
                return false;
            }
        }
        return true;
    }

    /**
     * True if {@code e} returns nodes from a step-like position: either a
     * raw LocationStep, or an ExtensionExpression introduced by
     * {@link #visitLocationStep(LocationStep)} to wrap an optimizable
     * LocationStep in a {@code #exist:optimize#} pragma. The pragma wrapper
     * preserves the wrapped step's node-yielding semantics, so distribution
     * over a union remains valid.
     */
    private boolean isStepLikeNodeExpr(final Expression e) {
        if (e instanceof LocationStep) {
            return true;
        }
        return e instanceof final ExtensionExpression ext
                && ext.getExpression() instanceof LocationStep;
    }

    /**
     * A Union is distributable over an outer path if every leaf branch is a
     * non-empty PathExpr consisting only of step-like node expressions
     * (raw LocationSteps, or LocationSteps wrapped in the optimizer's
     * {@code #exist:optimize#} ExtensionExpression -- see
     * {@link #isStepLikeNodeExpr(Expression)}). Nested Unions on either side
     * recurse: an n-ary union {@code A | B | C} parses as
     * {@code Union(Union(A, B), C)} where one branch wraps a Union.
     *
     * <p>This conservative check rules out branches that depend on the outer
     * context in a way distribution would break (e.g. branches containing
     * {@code position()} or {@code last()} as a top-level step expression,
     * which would parse as a FunctionCall step rather than a LocationStep).
     * Predicates within a LocationStep are fine -- they refer to the step's
     * own context, not the outer.
     */
    private boolean isDistributableUnion(final Union union) {
        return isDistributableBranch(union.getLeft())
                && isDistributableBranch(union.getRight());
    }

    private boolean isDistributableBranch(final PathExpr branch) {
        if (branch == null || branch.getLength() == 0) {
            return false;
        }
        // Single-step branch holding another Union: recurse for n-ary.
        if (branch.getLength() == 1 && branch.getExpression(0) instanceof final Union nested) {
            return isDistributableUnion(nested);
        }
        for (int i = 0; i < branch.getLength(); i++) {
            if (!isStepLikeNodeExpr(branch.getExpression(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Build a new Union whose branches are full distributed paths:
     * {@code outer.steps[0..i-1]} + branch.steps + {@code outer.steps[i+1..n]}
     * for each branch of {@code innerUnion}. Recurses into nested Unions so
     * n-ary cases get fully distributed.
     */
    private Union distributeOverUnion(final PathExpr outer, final int unionStepIndex,
                                       final Union innerUnion) {
        final PathExpr distributedLeft = distributeBranch(outer, unionStepIndex, innerUnion.getLeft());
        final PathExpr distributedRight = distributeBranch(outer, unionStepIndex, innerUnion.getRight());
        // Use the original outer PathExpr's static context, not the Optimizer's
        // own context field. When the Optimizer is invoked over an imported
        // module's AST, the two share the same module context — but when the
        // outer PathExpr was constructed in a different module from the one
        // currently driving the optimizer pass (e.g. a path inside a user
        // function called by a higher-level query), `this.context` is the
        // caller's context and lacks the namespace declarations needed to
        // resolve the prefixed names baked into the inner steps. Re-analysis
        // after the rewrite then raises a spurious XPST0081. See bug #TBD.
        final Union result = new Union(outer.getContext(), distributedLeft, distributedRight);
        result.setLocation(innerUnion.getLine(), innerUnion.getColumn());
        return result;
    }

    /**
     * Distribute the outer's surrounding steps over a single Union branch.
     * If the branch itself wraps a nested Union (the n-ary case), recurse to
     * produce a distributed Union and wrap it in a single-step PathExpr to
     * preserve the AST shape Union expects on its branches. Otherwise build
     * a fresh PathExpr containing the prefix + branch's steps + suffix.
     *
     * <p>Prefix/suffix LocationSteps are <em>cloned</em> per-branch via
     * {@link #cloneLocationStepIfPossible(Expression)} rather than shared.
     * Sharing causes a real runtime regression: {@link LocationStep#analyze}
     * mutates per-instance state (notably rewriting {@code //}'s axis from
     * descendant-or-self to descendant, and storing {@code parent},
     * {@code unordered}, {@code staticReturnType}, etc.). With one shared
     * step instance reachable from multiple branches, only the last branch
     * to analyze "wins" and downstream eval (index dispatch in particular)
     * loses the per-branch context, leaving the rewritten path no faster
     * than the original parens form. Cloning gives each branch its own
     * mutable state and matches the manual rewrite's runtime profile.
     * Non-LocationStep prefix expressions (VariableReference, FunctionCall,
     * etc.) are still shared -- their analyze paths don't carry destructive
     * per-branch state.
     */
    private PathExpr distributeBranch(final PathExpr outer, final int unionStepIndex,
                                       final PathExpr branch) {
        // See note in distributeOverUnion: take the static context from the
        // outer path being rewritten, not the Optimizer's own context.
        final XQueryContext outerContext = outer.getContext();
        if (branch.getLength() == 1 && branch.getExpression(0) instanceof final Union nested) {
            final Union distributedNested = distributeOverUnion(outer, unionStepIndex, nested);
            final PathExpr wrap = new PathExpr(outerContext);
            wrap.setLocation(branch.getLine(), branch.getColumn());
            wrap.add(distributedNested);
            return wrap;
        }
        final PathExpr distributed = new PathExpr(outerContext);
        distributed.setLocation(branch.getLine(), branch.getColumn());
        for (int j = 0; j < unionStepIndex; j++) {
            addStepWithParent(distributed, cloneLocationStepIfPossible(outer.getExpression(j)));
        }
        for (int j = 0; j < branch.getLength(); j++) {
            addStepWithParent(distributed, branch.getExpression(j));
        }
        for (int j = unionStepIndex + 1; j < outer.getLength(); j++) {
            addStepWithParent(distributed, cloneLocationStepIfPossible(outer.getExpression(j)));
        }
        return distributed;
    }

    /**
     * Add {@code step} to {@code branch} and update its {@code parent}
     * pointer. Setting the parent matters BEFORE the post-distribution
     * super-descent: visitLocationStep reads {@code locationStep.getParentExpression()}
     * to find the {@code RewritableExpression} it should call replace() on
     * when wrapping a predicated step in {@code (#exist:optimize#)}. Without
     * this, the LocationStep's parent still points at the original
     * pre-distribution branch PathExpr (or is null for cloned prefix steps),
     * so the wrap is inserted into a dead branch and the new branches end
     * up unwrapped -- a 5x perf miss observed empirically against the
     * manually-rewritten form.
     */
    private void addStepWithParent(final PathExpr branch, final Expression step) {
        branch.add(step);
        if (step instanceof final LocationStep ls) {
            ls.setParent(branch);
        }
    }

    /**
     * Return a per-branch-private copy of {@code e} if it is a simple
     * LocationStep (no predicates); otherwise return {@code e} unchanged.
     * The simple-step case covers {@code //}, {@code /}, {@code ..}, named
     * axis steps without filters -- the common shapes that appear as
     * outer-path prefixes in the rewrites this optimizer performs. Steps
     * carrying predicates are not cloned because re-creating Predicate
     * subtrees would require deep AST cloning machinery the engine doesn't
     * provide; in those cases we accept residual sharing rather than block
     * the rewrite. ExtensionExpression-wrapped steps fall through (the
     * wrapper is the optimizer's own {@code #exist:optimize#} pragma and
     * its inner LocationStep typically carries the predicates we'd need to
     * deep-clone anyway).
     */
    private Expression cloneLocationStepIfPossible(final Expression e) {
        if (e instanceof final LocationStep ls
                && (ls.getPredicates() == null || ls.getPredicates().length == 0)) {
            // Preserve the step's own static context — see note in distributeOverUnion.
            final LocationStep clone = new LocationStep(ls.getContext(), ls.getAxis(), ls.getTest());
            clone.setAbbreviated(ls.isAbbreviated());
            clone.setLocation(ls.getLine(), ls.getColumn());
            return clone;
        }
        return e;
    }

    @Override
    public void visitFilteredExpr(final FilteredExpression filtered) {
        super.visitFilteredExpr(filtered);

        // check if filtered expression can be simplified:
        // handles expressions like //foo/(baz)[...]
        if (filtered.getExpression() instanceof final LocationStep step) {
            // single location step: simplify by directly attaching it to the parent path expression
            final Expression parent = filtered.getParent();
            if (parent instanceof final RewritableExpression rewritableParentExpression) {
                final List<Predicate> preds = filtered.getPredicates();
                final boolean optimizable = hasOptimizable(preds);
                if (optimizable) {
                    // copy predicates
                    for (Predicate pred : preds) {
                        step.addPredicate(pred);
                    }
                    rewritableParentExpression.replace(filtered, step);
                    step.setParent(parent);
                    visitLocationStep(step);
                    return;
                }
            }
        }

        // check if there are any predicates which could be optimized
        final List<Predicate> preds = filtered.getPredicates();
        final boolean optimize = hasOptimizable(preds) && !hasConstantFalsePredicate(preds);
        if (optimize) {
            // we found at least one Optimizable. Rewrite the whole expression and
            // enclose it in an (#exist:optimize#) pragma.
            final Expression parent = filtered.getParent();
            if (!(parent instanceof final RewritableExpression path)) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("Parent expression: {} of step does not implement RewritableExpression", parent.getClass().getName());
                }
                return;
            }
            if (LOG.isTraceEnabled()) {
                LOG.trace("Rewriting expression: {}", ExpressionDumper.dump(filtered));
            }

            hasOptimized = true;

            try {
                // Create the pragma
                final ExtensionExpression extension = new ExtensionExpression(context);
                extension.addPragma(new Optimize(extension, context, Optimize.OPTIMIZE_PRAGMA, null, false));
                extension.setExpression(filtered);
                // Replace the old expression with the pragma
                path.replace(filtered, extension);
            } catch (final XPathException e) {
                LOG.warn("Failed to optimize expression: {}: {}", filtered, e.getMessage(), e);
            }
        }
    }

    private boolean hasOptimizable(final List<Predicate> preds) {
        // walk through the predicates attached to the current location step.
        // try to find a predicate containing an expression which is an instance
        // of Optimizable.
        boolean optimizable = false;
        for (int i = 0; i < preds.size(); i++) {
            preds.get(i).accept(findOptimizable);
            @Nullable final Optimizable[] list = findOptimizable.getOptimizables();
            findOptimizable.reset();
            if (list != null && (i > 0 || list.length > 1) && hasNonFilter(list)) {
                // pre-selection evaluates it before the predicates in front of it, or after the other index
                // expressions of its own predicate: only a filter gives the same result in either order, so the
                // step is evaluated as written
                return false;
            }
            optimizable |= canOptimize(list);
        }
        return optimizable;
    }

    private static boolean hasNonFilter(final Optimizable[] list) {
        for (final Optimizable optimizable : list) {
            if (!optimizable.isFilter()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Decide whether to wrap a LocationStep's predicates in
     * {@code (#exist:optimize#)}. Returns {@code true} only when at least one
     * predicate is index-eligible AND no predicate folds to compile-time
     * false (see GH-3918).
     */
    private boolean shouldWrapWithOptimizePragma(@Nullable final Predicate[] preds) {
        if (preds == null) {
            return false;
        }
        return hasOptimizable(Arrays.asList(preds)) && !hasConstantFalsePredicate(preds);
    }

    /**
     * Returns true if {@code preds} contains a predicate that is structurally
     * independent of the context node and folds to effective-boolean
     * {@code false} at compile time. When this happens the surrounding step
     * yields the empty sequence regardless of any other predicates, so
     * wrapping the step in {@code (#exist:optimize#)} just adds a per-node
     * index pre-select that the result will discard. See GH-3918.
     */
    private boolean hasConstantFalsePredicate(@Nullable final Predicate[] preds) {
        return preds != null && hasConstantFalsePredicate(Arrays.asList(preds));
    }

    private boolean hasConstantFalsePredicate(final List<Predicate> preds) {
        for (final Predicate pred : preds) {
            if (foldsToFalse(pred)) {
                return true;
            }
        }
        return false;
    }

    private boolean foldsToFalse(final Predicate pred) {
        // Structural check first: the predicate's expression tree must not
        // touch the context node (LocationStep), bound variables, or
        // user-defined functions / FLWOR bindings. The conservative default
        // in Function.getDependencies() makes the dependency bitmask itself
        // unreliable for builtin functions on literal arguments
        // (see GH-3918), so we walk the tree explicitly.
        final ContextDependencyChecker checker = new ContextDependencyChecker();
        pred.accept(checker);
        if (checker.contextDependent) {
            return false;
        }
        // Compile-time-evaluate the predicate. Builtin functions are
        // assumed deterministic for the arguments we accept (literals,
        // operators, other builtins). Any failure means we cannot fold.
        try {
            final Sequence result = pred.preprocess();
            return result != null && !result.effectiveBooleanValue();
        } catch (final XPathException e) {
            return false;
        }
    }

    /**
     * Marks an expression tree as context-dependent if it references the
     * context node, a variable, a user-defined function, or a FLWOR binding.
     * Walks builtin function arguments and operator operands so that nested
     * occurrences are caught.
     */
    private static final class ContextDependencyChecker extends DefaultExpressionVisitor {
        private static final int CONTEXT_BITS = Dependency.CONTEXT_ITEM
                | Dependency.CONTEXT_SET
                | Dependency.CONTEXT_POSITION;

        private boolean contextDependent;

        @Override
        public void visitLocationStep(final LocationStep locationStep) {
            contextDependent = true;
        }

        @Override
        public void visitVariableReference(final VariableReference ref) {
            contextDependent = true;
        }

        @Override
        public void visitFunctionCall(final FunctionCall call) {
            contextDependent = true;
        }

        @Override
        public void visitUserFunction(final UserDefinedFunction function) {
            contextDependent = true;
        }

        @Override
        public void visitForExpression(final ForExpr forExpr) {
            contextDependent = true;
        }

        @Override
        public void visitLetExpression(final LetExpr letExpr) {
            contextDependent = true;
        }

        @Override
        public void visitWindowExpression(final WindowExpr windowExpr) {
            contextDependent = true;
        }

        @Override
        public void visitBuiltinFunction(final Function function) {
            if (contextDependent) {
                return;
            }
            // Optimizable builtins (range:eq, ft:query-field, lucene:query-field,
            // etc.) rely on the (#exist:optimize#) wrap to drive their index
            // pre-select. Their argument lists may look literal-only, but
            // dropping the wrap changes their evaluation path and results.
            // Treat them as context-dependent so the gate never strips a wrap
            // whose whole purpose is to feed an Optimizable predicate.
            if (function instanceof Optimizable) {
                contextDependent = true;
                return;
            }
            // No-arg builtins have no input besides the dynamic context, so
            // any context dependency they declare is real (not the conservative
            // Function default applied to literal arguments). Trust the
            // declared dependencies here. Builtins like fn:true(), fn:false(),
            // and fn:current-dateTime() declare NO_DEPENDENCY and remain
            // context-free; fn:position(), fn:last(), fn:name(), and
            // fn:local-name() declare CONTEXT_* and are correctly flagged.
            // The runtime safety net (preprocess() throws XPDY0002 on null
            // context) still backs this path for any future builtin that
            // does not declare its dependencies accurately.
            if (function.getArgumentCount() == 0
                    && (function.getDependencies() & CONTEXT_BITS) != 0) {
                contextDependent = true;
                return;
            }
            super.visitBuiltinFunction(function);
        }
    }

    @Override
    public void visitAndExpr(final OpAnd and) {
        if (predicates > 0) {
            // inside a filter expression, we can often replace a logical and with
            // a chain of filters, which can then be further optimized
            Expression parent = and.getParent();
            if (!(parent instanceof PathExpr)) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("Parent expression of boolean operator is not a PathExpr: {}", parent);
                }
                return;
            }

            final PathExpr path;
            final Predicate predicate;
            if (parent instanceof Predicate predicate1) {
                predicate = predicate1;
                path = predicate;
            } else {
                path = (PathExpr) parent;
                parent = path.getParent();
                if (!(parent instanceof Predicate) || path.getLength() > 1) {
                    LOG.debug("Boolean operator is not a top-level expression in the predicate: {}", parent == null ? "?" : parent.getClass().getName());
                    return;
                }
                predicate = (Predicate) parent;
            }

            // The predicate splitting optimization only applies when the
            // predicate belongs to a LocationStep — not a FilteredExpression
            // or other expression type that also carries predicates.
            if (!(predicate.getParent() instanceof LocationStep)) {
                return;
            }

            if (splittingChangesTheAnswer(and)) {
                return;
            }

            if (LOG.isTraceEnabled()) {
                LOG.trace("Rewriting boolean expression: {}", ExpressionDumper.dump(and));
            }
            hasOptimized = true;
            final LocationStep step = (LocationStep) predicate.getParent();
            final Predicate newPred = new Predicate(context);
            newPred.add(simplifyPath(and.getRight()));
            step.insertPredicate(predicate, newPred);
            path.replace(and, simplifyPath(and.getLeft()));
        } else if (and.isRewritable()) {
        	and.getLeft().accept(this);
			and.getRight().accept(this);
        }
    }

    /**
     * [a and b] is [a][b] only if neither operand asks for the position or the size of the context, as the second
     * predicate would count the nodes the first one kept, and neither can be a number, which alone in a predicate
     * selects by position while in "and" it is true or false.
     */
    private boolean splittingChangesTheAnswer(final OpAnd and) {
        return Dependency.dependsOn(and, Dependency.CONTEXT_POSITION)
                || canBeNumber(and.getLeft()) || canBeNumber(and.getRight());
    }

    private boolean canBeNumber(final Expression operand) {
        final Expression expression = simplifyPath(operand);
        // a comparison may report the type of its left operand, but never selects by position
        if (expression instanceof GeneralComparison) {
            return false;
        }
        final int type = expression.returnsType();
        return type != Type.BOOLEAN && !Type.subTypeOf(type, Type.NODE);
    }

    @Override
    public void visitOrExpr(final OpOr or) {
    	if (or.isRewritable()) {
        	or.getLeft().accept(this);
			or.getRight().accept(this);
        }
	}

    @Override
    public void visitGeneralComparison(final GeneralComparison comparison) {
        // Check if the left operand is a path expression ending in a
        // text() step. This step is unnecessary and makes it hard
        // to further optimize the expression. We thus try to remove
        // the extra text() step automatically.
        // TODO should insert a pragma instead of removing the step
        // we don't know at this point if there's an index to use
//        Expression expr = comparison.getLeft();
//        if (expr instanceof PathExpr) {
//            PathExpr pathExpr = (PathExpr) expr;
//            Expression last = pathExpr.getLastExpression();
//            if (pathExpr.getLength() > 1 && last instanceof Step && ((Step)last).getTest().getType() == Type.TEXT) {
//                pathExpr.remove(last);
//            }
//        }
        comparison.getLeft().accept(this);
        comparison.getRight().accept(this);
    }

    @Override
    public void visitPredicate(final Predicate predicate) {
        ++predicates;
        super.visitPredicate(predicate);
        --predicates;
    }

    /**
     * Check if a global variable can be inlined, usually if it
     * references a literal value or sequence thereof.
     *
     * @param ref the variable reference
     */
    @Override
    public void visitVariableReference(final VariableReference ref) {
        final String ns = ref.getName().getNamespaceURI();
        if (ns != null && !ns.isEmpty()) {

            final Module[] modules = context.getModules(ns);
            if (isNotEmpty(modules)) {
                for (final Module module : modules) {
                    if (module != null && !module.isInternalModule()) {
                        final Collection<VariableDeclaration> vars = ((ExternalModule) module).getVariableDeclarations();
                        for (final VariableDeclaration var: vars) {
                            if (var.getName().equals(ref.getName()) && var.getExpression().isPresent()) {
                                var.getExpression().get().accept(this);
                                final Expression expression = simplifyPath(var.getExpression().get());
                                final InlineableVisitor visitor = new InlineableVisitor();
                                expression.accept(visitor);
                                if (visitor.isInlineable()) {
                                    final Expression parent = ref.getParent();
                                    if (parent instanceof final RewritableExpression parentRewritableExpression) {
                                        if (LOG.isDebugEnabled()) {
                                            LOG.debug("{} line {}: inlining variable {}", ref.getSource().toString(), ref.getLine(), ref.getName());
                                        }
                                        parentRewritableExpression.replace(ref, expression);
                                    }
                                }

                                return;  // exit function!
                            }
                        }
                    }
                }
            }
        }
    }

    private boolean canOptimize(@Nullable final Optimizable[] list) {
        if (list == null || list.length == 0) {
            return false;
        }

        for (final Optimizable optimizable : list) {
            // the key is computed once for all the nodes of the step: not for a key that has a value for each node
            if (optimizable.keyReadsFocus()) {
                return false;
            }
            final int axis = optimizable.getOptimizeAxis();
            if (!(axis == Constants.CHILD_AXIS || axis == Constants.DESCENDANT_AXIS ||
                    axis == Constants.DESCENDANT_SELF_AXIS || axis == Constants.ATTRIBUTE_AXIS ||
                    axis == Constants.DESCENDANT_ATTRIBUTE_AXIS || axis == Constants.SELF_AXIS
            )) {
                return false;
            }
        }
        return true;
    }

    private int reverseAxis(final int axis) {
        return switch (axis) {
            case Constants.CHILD_AXIS -> Constants.PARENT_AXIS;
            case Constants.DESCENDANT_AXIS -> Constants.ANCESTOR_AXIS;
            case Constants.DESCENDANT_SELF_AXIS -> Constants.ANCESTOR_SELF_AXIS;
            default -> Constants.UNKNOWN_AXIS;
        };
    }

    private static Expression simplifyPath(final Expression expression) {
        if (!(expression instanceof final PathExpr path)) {
            return expression;
        }

        if (path.getLength() != 1) {
            return path;
        }

        return path.getExpression(0);
    }

    /**
     * Strips the wrappers the parser puts around an operand: any number of single-step
     * {@link PathExpr}s (see {@link #simplifyPath}), and the {@link InternalFunctionCall} that every
     * built-in function call is wrapped in.
     *
     * @param expression the operand
     * @return the expression underneath the wrappers, or null if {@code expression} is null
     */
    public static @Nullable Expression unwrapOperand(@Nullable final Expression expression) {
        if (expression == null) {
            return null;
        }
        final Expression simplified = simplifyPath(expression);
        if (simplified != expression) {
            return unwrapOperand(simplified);
        }
        if (expression instanceof final InternalFunctionCall call) {
            return unwrapOperand(call.getFunction());
        }
        return expression;
    }

    /**
     * Try to find an expression object implementing interface Optimizable.
     */
    public static class FindOptimizable extends BasicExpressionVisitor {
        private @Nullable Optimizable[] optimizables = null;

        public @Nullable Optimizable[] getOptimizables() {
            return optimizables;
        }

        @Override
        public void visitPathExpr(final PathExpr expression) {
            for (int i = 0; i < expression.getLength(); i++) {
                final Expression next = expression.getExpression(i);
                next.accept(this);
            }
        }

        @Override
        public void visitGeneralComparison(final GeneralComparison comparison) {
            addOptimizable(comparison);
        }

        @Override
        public void visitPredicate(final Predicate predicate) {
            final Expression inner = predicate.getExpression(0);
            if (visitQuantifiedMatch(unwrapOperand(inner))) {
                return;
            }
            inner.accept(this);
        }

        /**
         * Recognizes {@code some $v in PATH satisfies f($v, ...)} where {@code f} is optimizable,
         * and points {@code f} at {@code PATH} so the range index can serve it.
         *
         * <p>This spelling is the specification-conformant way to ask "does any of these match?"
         * for a function whose signature takes a single item. Without this, such a predicate falls
         * back to evaluating the quantifier item by item, which is exactly the work the index
         * exists to avoid -- so the conformant spelling would be the slow one.</p>
         *
         * <p>Quantified expressions are invisible to {@link ExpressionVisitor}, which has no visit
         * method for them, so this is matched directly rather than through an {@code accept} call.</p>
         *
         * @param expression the predicate's expression
         * @return true if this was an optimizable quantified match, and has been registered
         */
        private boolean visitQuantifiedMatch(final Expression expression) {
            if (!(expression instanceof final QuantifiedExpression quantified)) {
                return false;
            }

            // "every" cannot use the index: it needs the non-matching nodes, which a
            // lookup by definition does not return.
            if (quantified.getType() != FLWORClause.ClauseType.SOME) {
                return false;
            }

            final QName boundVariable = quantified.getVariable();
            final Expression boundSequence = quantified.getInputSequence();
            if (boundVariable == null || boundSequence == null) {
                return false;
            }

            // The satisfies clause must be the optimizable call itself. Anything larger -- a
            // disjunction, say -- would make narrowing the candidate set unsound, because a node
            // could qualify through the other branch.
            if (!(unwrapOperand(quantified.getReturnExpression()) instanceof final Function function)
                    || !(function instanceof final BoundSequenceOptimizable optimizable)
                    || !isReferenceTo(boundVariable, function)) {
                return false;
            }

            // preSelect evaluates the remaining arguments once, outside the quantifier, where the
            // bound variable does not exist. A pattern such as matches($v, $v) is legal XQuery, so
            // decline rather than evaluate it unbound.
            if (!remainingArgumentsAreIndependentOf(boundVariable, function)) {
                return false;
            }

            optimizable.optimizeOverBoundSequence(boundSequence);
            addOptimizable(optimizable);
            return true;
        }

        /** The bound variable must be the argument the function would otherwise index on. */
        private boolean isReferenceTo(final QName boundVariable, final Function function) {
            if (function.getArgumentCount() == 0) {
                return false;
            }
            return unwrapOperand(function.getArgument(0)) instanceof final VariableReference ref
                    && boundVariable.equals(ref.getName());
        }

        /**
         * Strips the checks the compiler wraps around a function argument to enforce its declared
         * type, along with the wrappers {@link #unwrapOperand} removes.
         */
        private static @Nullable Expression unwrapArgumentChecks(final Expression argument) {
            Expression current = unwrapOperand(argument);
            while (current instanceof DynamicCardinalityCheck || current instanceof DynamicTypeCheck
                    || current instanceof Atomize || current instanceof UntypedValueCheck) {
                current = unwrapOperand(current.getSubExpression(0));
            }
            return current;
        }

        /**
         * True if every argument after the first is a literal or a reference to a variable other
         * than {@code boundVariable}, so that evaluating it once, outside the quantifier, gives the
         * value it has on every iteration.
         *
         * <p>This is an allowlist rather than a search for references to the bound variable. The
         * expression visitors do not see into every kind of expression -- a quantified expression,
         * for one, has no visit method -- so a search could miss a reference and optimize a query
         * it must not. Literal and variable patterns cover how the quantified form is written in
         * practice.</p>
         */
        private boolean remainingArgumentsAreIndependentOf(final QName boundVariable, final Function function) {
            for (int i = 1; i < function.getArgumentCount(); i++) {
                final Expression argument = unwrapArgumentChecks(function.getArgument(i));
                final boolean independent = argument instanceof LiteralValue
                        || (argument instanceof final VariableReference ref && !boundVariable.equals(ref.getName()));
                if (!independent) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public void visitBuiltinFunction(final Function function) {
            if (function instanceof final Optimizable optimizable) {
                addOptimizable(optimizable);
            }
        }

        private void addOptimizable(final Optimizable optimizable) {
            if (optimizables == null) {
                optimizables = new Optimizable[1];
            } else {
                optimizables = Arrays.copyOf(optimizables, optimizables.length + 1);
            }
            optimizables[optimizables.length - 1] = optimizable;
        }

        /**
         * Reset this visitor for reuse.
         *
         * Clears the known {@link #optimizables}.
         */
        public void reset() {
            this.optimizables = null;
        }
    }

    /**
     * Traverses an expression subtree to check if it could be inlined.
     */
    static class InlineableVisitor extends DefaultExpressionVisitor {

        private boolean inlineable = true;

        public boolean isInlineable() {
            return inlineable;
        }

        @Override
        public void visit(final Expression expr) {
            if (expr instanceof LiteralValue) {
                return;
            }

            if (expr instanceof Atomize ||
                    expr instanceof DynamicCardinalityCheck ||
                    expr instanceof DynamicNameCheck ||
                    expr instanceof DynamicTypeCheck ||
                    expr instanceof UntypedValueCheck ||
                    expr instanceof ConcatExpr ||
                    expr instanceof ArrayConstructor) {
                expr.accept(this);
            } else {
                inlineable = false;
            }
        }

        @Override
        public void visitPathExpr(final PathExpr expr) {
            // continue to check for numeric operators and other simple constructs,
            // abort for all other path expressions with length > 1
            if (expr instanceof OpNumeric ||
                    expr instanceof SequenceConstructor ||
                    expr.getLength() == 1) {
                super.visitPathExpr(expr);
            } else {
                inlineable = false;
            }
        }

        @Override
        public void visitUserFunction(final UserDefinedFunction function) {
            inlineable = false;
        }

        @Override
        public void visitBuiltinFunction(final Function function) {
            inlineable = false;
        }

        @Override
        public void visitFunctionCall(final FunctionCall call) {
            inlineable = false;
        }

        @Override
        public void visitForExpression(final ForExpr forExpr) {
            inlineable = false;
        }

        @Override
        public void visitLetExpression(final LetExpr letExpr) {
            inlineable = false;
        }

        @Override
        public void visitOrderByClause(final OrderByClause orderBy) {
            inlineable = false;
        }

        @Override
        public void visitGroupByClause(final GroupByClause groupBy) {
            inlineable = false;
        }

        @Override
        public void visitWhereClause(final WhereClause where) {
            inlineable = false;
        }

        @Override
        public void visitConditional(final ConditionalExpression conditional) {
            inlineable = false;
        }

        @Override
        public void visitLocationStep(final LocationStep locationStep) {
        }

        @Override
        public void visitPredicate(final Predicate predicate) {
            super.visitPredicate(predicate);
        }

        @Override
        public void visitDocumentConstructor(final DocumentConstructor constructor) {
            inlineable = false;
        }

        @Override
        public void visitElementConstructor(final ElementConstructor constructor) {
            inlineable = false;
        }

        @Override
        public void visitTextConstructor(final DynamicTextConstructor constructor) {
            inlineable = false;
        }

        @Override
        public void visitAttribConstructor(final AttributeConstructor constructor) {
            inlineable = false;
        }

        @Override
        public void visitAttribConstructor(final DynamicAttributeConstructor constructor) {
            inlineable = false;
        }

        @Override
        public void visitUnionExpr(final Union union) {
            inlineable = false;
        }

        @Override
        public void visitIntersectionExpr(final Intersect intersect) {
            inlineable = false;
        }

        @Override
        public void visitVariableDeclaration(final VariableDeclaration decl) {
            inlineable = false;
        }

        @Override
        public void visitTryCatch(final TryCatchExpression tryCatch) {
            inlineable = false;
        }

        @Override
        public void visitCastExpr(final CastExpression expression) {
            inlineable = false;
        }

        @Override
        public void visitGeneralComparison(GeneralComparison comparison) {
            inlineable = false;
        }

        @Override
        public void visitAndExpr(final OpAnd and) {
            inlineable = false;
        }

        @Override
        public void visitOrExpr(final OpOr or) {
            inlineable = false;
        }

        @Override
        public void visitFilteredExpr(final FilteredExpression filtered) {
            inlineable = false;
        }

        @Override
        public void visitVariableReference(final VariableReference ref) {
            inlineable = false;
        }
    }
}
