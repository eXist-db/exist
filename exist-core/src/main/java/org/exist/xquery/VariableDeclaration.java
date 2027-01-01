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
import org.exist.xquery.util.ExpressionDumper;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceType;
import org.exist.xquery.value.Type;

import org.jspecify.annotations.Nullable;
import java.util.Optional;

/**
 * A global variable declaration (with: declare variable). Variable bindings within
 * for and let expressions are handled by {@link org.exist.xquery.ForExpr} and
 * {@link org.exist.xquery.LetExpr}.
 *
 * @author wolf
 */
public class VariableDeclaration extends AbstractExpression implements RewritableExpression {

    final QName qname;
    Optional<Expression> expression;
    SequenceType sequenceType = null;
    boolean analyzeDone = false;
    /** True for an external variable declaration ({@code declare variable $x external [:= ...]}). When
     *  it carries a default value, eval() prefers a value supplied by the external environment over
     *  that default, per XQuery 3.1 §4.15. */
    private boolean isExternal = false;
    /** True if the external variable already had a value when the query was compiled. In a main query, a value
     *  that does not match the declared type is accepted then: callers pass, for example, a text node for an
     *  {@code xs:string} to {@code util:eval-with-context}. A local variable of the query that calls
     *  {@code util:eval} counts as a value too. */
    private boolean isBoundAtCompileTime = false;

    public VariableDeclaration(final XQueryContext context, final QName qname, final Expression expr) {
        super(context);
        this.qname = qname;
        this.expression = Optional.ofNullable(expr);
    }

    public QName getName() {
        return qname;
    }

    public boolean isExternal() {
        return isExternal;
    }

    /**
     * Marks this as an external variable declaration. Set by the parser for
     * {@code declare variable $x external} (with or without a default value).
     *
     * @param external whether this declaration is external
     */
    public void setExternal(final boolean external) {
        this.isExternal = external;
    }

    /**
     * Marks this as an external variable which had a value when the query was compiled. Set by the parser.
     *
     * @param boundAtCompileTime whether the variable had a value at compile time
     */
    public void setBoundAtCompileTime(final boolean boundAtCompileTime) {
        this.isBoundAtCompileTime = boundAtCompileTime;
    }

    /**
     * Set the sequence type of the variable.
     *
     * @param type the sequence type
     */
    public void setSequenceType(final SequenceType type) {
        this.sequenceType = type;
    }

    public SequenceType getSequenceType() {
        return sequenceType;
    }

    @Override
    public void analyze(final AnalyzeContextInfo contextInfo) throws XPathException {
        contextInfo.setParent(this);
        // a value bound before the query was compiled stays bound
        final Variable supplied = isExternal ? suppliedExternalValue() : null;
        final Variable var = (supplied != null) ? supplied : new VariableImpl(qname);
        // a supplied value cannot be circular, and the variable may belong to the caller of util:eval
        var.setIsInitialized(supplied != null);

        if (!analyzeDone) {
            final Module[] modules = context.getModules(qname.getNamespaceURI());

            // can we find a module which declared this variable
            final Module myModule = findDeclaringModule(modules);

            if (myModule != null) {
                // NOTE: duplicate var declaration is handled in the XQuery tree parser, and may throw XQST0049
                myModule.declareVariable(var);
            } else {
                // NOTE: duplicate var declaration is handled in the XQuery tree parser, and may throw XQST0049
                context.declareGlobalVariable(var);
            }
            analyzeDone = true;
        }
        analyzeExpression(contextInfo);
        var.setIsInitialized(true);
    }

    /**
     * The global variable for this declaration if the external environment has already supplied it a
     * value (i.e. it was bound before execution), otherwise {@code null}. Lets an external variable's
     * supplied value take precedence over its declared default.
     *
     * @return the supplied variable, or {@code null} if none was supplied
     */
    private @Nullable Variable suppliedExternalValue() {
        final Variable existing = context.resolveGlobalVariable(qname);
        return existing != null && existing.getValue() != null ? existing : null;
    }

    private @Nullable Module findDeclaringModule(@Nullable final Module[] modules) {
        if (modules != null && modules.length > 0) {
            for (final Module module : modules) {
                if (module instanceof ExternalModule) {
                    if (((ExternalModuleImpl)module).getSource().equals(context.getSource())) {
                        return module;
                    }
                } else if (module instanceof InternalModule) {
                    //TODO(AR) implement
                    throw new UnsupportedOperationException("TODO(AR) implement");
                    //context.getSource().pathOrContentOrShortIdentifier().equals(module.loc)
                }
            }
        }

        return null;
    }

    /**
     * Analyze just the expression. For dynamically imported modules this needs to be done one time
     * after import.
     *
     * @param contextInfo context information
     * @throws XPathException in case of static error
     */
    public void analyzeExpression(final AnalyzeContextInfo contextInfo) throws XPathException {
        if (expression.isPresent()) {
            expression.get().analyze(contextInfo);
        }
    }

    @Override
    public Sequence eval(final Sequence contextSequence, final Item contextItem) throws XPathException {
        if (context.getProfiler().isEnabled()) {
            context.getProfiler().start(this);
            context.getProfiler().message(this, Profiler.DEPENDENCIES, "DEPENDENCIES", Dependency.getDependenciesName(this.getDependencies()));
            if (contextSequence != null) {
                context.getProfiler().message(this, Profiler.START_SEQUENCES, "CONTEXT SEQUENCE", contextSequence);
            }
        }

        context.pushInScopeNamespaces(false);
        try {
            final Module myModule = findDeclaringModule(context.getRootModules(qname.getNamespaceURI()));

            context.pushDocumentContext();
            try {
                context.prologEnter(this);
                if (isExternal && myModule == null && (isBoundAtCompileTime || expression.isEmpty())
                        && context.resolveLocalVariable(qname) != null) {
                    // in util:eval, a local variable of the calling query hides this one, but not in functions:
                    // they need the default if the query was compiled without a value
                    return null;
                }
                if (expression.isPresent()) {
                    // An external variable declared *with* a default value: a value supplied by the
                    // external environment takes precedence over the default (XQuery 3.1 §4.15). A
                    // plain (non-external) global declaration always evaluates its expression.
                    final Variable supplied = isExternal && myModule == null
                            ? suppliedExternalValue() : null;
                    if (supplied != null) {
                        if (!isBoundAtCompileTime) {
                            supplied.setSequenceType(sequenceType);
                            supplied.checkType();
                        }
                    } else {
                        // normal variable declaration, or external var falling back to its default
                        final Sequence seq = expression.get().eval(contextSequence, null);
                        final Variable var;
                        if (myModule != null) {
                            var = myModule.declareVariable(qname, seq);
                            var.setSequenceType(sequenceType);
                            var.checkType();
                        } else {
                            var = new VariableImpl(qname);
                            var.setValue(seq);
                            var.setSequenceType(sequenceType);
                            var.checkType();
                            context.declareGlobalVariable(var);
                        }

                        if (context.getProfiler().isEnabled()) {
                            //Note : that we use seq but we return Sequence.EMPTY_SEQUENCE
                            context.getProfiler().end(this, "", seq);
                        }
                    }
                } else {
                    // external variable without default
                    final Variable external = context.resolveGlobalVariable(qname);
                    if (external == null) {
                        // If no value is provided for the variable by the external environment, and VarDefaultValue
                        // is not specified, then a dynamic error is raised [err:XPDY0002]
                        throw new XPathException(this, ErrorCodes.XPDY0002, "no value specified for external variable " +
                                qname);
                    }
                    if (!isBoundAtCompileTime) {
                        external.setSequenceType(sequenceType);
                    }

                    if (myModule != null) {
                        // declare on module
                        myModule.declareVariable(external);
                    }
                }
            } finally {
                context.popDocumentContext();
            }
        } finally {
            context.popInScopeNamespaces();
        }

        return null;
    }

    @Override
    public void dump(final ExpressionDumper dumper) {
        dumper.nl().display("declare variable $").display(qname.toString(), line);
        if (sequenceType != null) {
            dumper.display(" as ").display(sequenceType.toString());
        }
        dumper.display("{");
        dumper.startIndent();
        expression.ifPresent(e -> e.dump(dumper));
        dumper.endIndent();
        dumper.nl().display("}").nl();
    }

    public
    @Override String toString() {
        final StringBuilder result = new StringBuilder();
        result.append("declare variable $").append(qname);
        if (sequenceType != null) {
            result.append(" as ").append(sequenceType);
        }
        if (expression.isPresent()) {
            result.append("{");
            result.append(expression);
            result.append("}");
        }
        return result.toString();
    }

    @Override
    public int returnsType() {
        return expression.map(Expression::returnsType).orElse(Type.ITEM);
    }

    @Override
    public int getDependencies() {
        return Dependency.CONTEXT_SET;
    }

    @Override
    public Cardinality getCardinality() {
        return expression.isPresent() ? expression.get().getCardinality() : Cardinality.ONE_OR_MORE;
    }

    public Optional<Expression> getExpression() {
        return expression;
    }

    /* RewritableExpression API */

    @Override
    public void replace(final Expression oldExpr, final Expression newExpr) {
        if (expression.isPresent() && expression.get() == oldExpr) {
            this.expression = Optional.ofNullable(newExpr);
        }
    }

    @Override
    public Expression getPrevious(final Expression current) {
        return null;
    }

    @Override
    public Expression getFirst() {
        return null;
    }

    @Override
    public void remove(final Expression oldExpr) throws XPathException {
    }

    /* END RewritableExpression API */

    @Override
    public boolean allowMixedNodesInReturn() {
        return true;
    }

    @Override
    public void accept(final ExpressionVisitor visitor) {
        visitor.visitVariableDeclaration(this);
    }

    @Override
    public void resetState(final boolean postOptimization) {
        super.resetState(postOptimization);
        expression.ifPresent(e -> e.resetState(postOptimization));
        if (!postOptimization) {
            analyzeDone = false;
        }
    }
}
