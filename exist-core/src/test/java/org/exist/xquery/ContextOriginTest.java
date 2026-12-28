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

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.functions.fn.FunMatches;
import org.exist.xquery.value.IntegerValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What a predicate's nodes are taken to come from. Only {@link ContextOrigin#CONTEXT} is evaluated set-wise, so a
 * common form that stops being one of those gets slower without any answer changing.
 */
class ContextOriginTest {

    @RegisterExtension
    static final ExistEmbeddedServer server = new ExistEmbeddedServer(true, true);

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', value = {
            "c = $k; CONTEXT",
            "@n = $k; CONTEXT",
            "c eq $k; CONTEXT",
            "c; CONTEXT",
            "c/d; CONTEXT",
            "c | @n; CONTEXT",
            "c or d; CONTEXT",
            "c except $x; CONTEXT",
            "matches(c, $k); CONTEXT",
            "c[$x]; CONTEXT",
            "$x; INDEPENDENT",
            "$x/..; INDEPENDENT",
            "$x/@n = 'y'; INDEPENDENT",
            "$x[1]; INDEPENDENT",
            "($x, $x); INDEPENDENT",
            "($x, ()); MIXED",
            "c or (); MIXED",
            "($x, (), c); MIXED",
            "$x | c; MIXED",
            "$x or c; MIXED",
            "c/$x; MIXED",
            "($x, c); MIXED",
            "$x ! .; INDEPENDENT",
            "c ! .; CONTEXT",
            "[ c ]?1; CONTEXT",
            "[ $x ]?1; INDEPENDENT",
            "map { 'a': c }?a; CONTEXT",
            "map { 'a': $x }?a; INDEPENDENT",
            "c => reverse(); CONTEXT",
            "reverse($x); INDEPENDENT",
            "unordered(c); CONTEXT",
            "head(c); MIXED",
            "c ! $x; MIXED",
            "$x/@n = $k; INDEPENDENT",
            "$x/@n = @n; MIXED",
            "$x/@n eq @n; MIXED",
            "matches($x, $k); INDEPENDENT",
            "matches($x, @n); MIXED",
            "map { 1: $x }?1; INDEPENDENT",
            "let $v := 1 return c; CONTEXT",
            "let $v := 'y' return c = $v; CONTEXT",
            "let $a := 1, $b := 'y' return c = $b; CONTEXT",
            "let $v := $x return c[. = $v]; CONTEXT",
            "let $v := @n return c[. = $v]; MIXED",
            "let $v := . return c; MIXED",
            "let $v := position() return c[$v]; MIXED",
            "let $v := 1 return $x; MIXED",
            "let $v := c return $v; MIXED",
    })
    void origin(final String predicate, final ContextOrigin expected)
            throws EXistException, XPathException, PermissionDeniedException {
        final String query = "declare variable $k := 'y'; declare variable $x := <d/>; <a/>//b[" + predicate + "]";
        final BrokerPool pool = server.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final PathExpr compiled = (PathExpr) broker.getBrokerPool().getXQueryService().compile(new XQueryContext(pool), query);
            final List<Predicate> predicates = new ArrayList<>();
            compiled.accept(new DefaultExpressionVisitor() {
                @Override
                public void visitLocationStep(final LocationStep step) {
                    if (step.getPredicates() != null) {
                        predicates.addAll(List.of(step.getPredicates()));
                    }
                }
            });
            assertEquals(expected, predicates.getFirst().getSubExpression(0).contextOrigin());
        }
    }

    /**
     * A part asked twice by the expression around it is asked 2^n times at depth n.
     */
    @Test
    void nestedFunctionsAskTheirArgumentOnce() throws XPathException {
        final XQueryContext context = new XQueryContext(server.getBrokerPool());
        assertAskedOnce(context, ContextOrigin.CONTEXT, inner -> {
            final FunMatches matches = new FunMatches(context, FunMatches.signatures[0]);
            matches.setArguments(List.of(inner, one(context)));
            return matches;
        });
    }

    /** The left side of except is looked at again when its nodes are not the context's. */
    @Test
    void nestedExceptAsksItsLeftSideOnce() throws XPathException {
        final XQueryContext context = new XQueryContext(server.getBrokerPool());
        assertAskedOnce(context, ContextOrigin.MIXED, inner -> new Except(context, path(context, inner), path(context, one(context))));
    }

    @FunctionalInterface
    private interface Wrap {
        Expression apply(Expression inner) throws XPathException;
    }

    private static void assertAskedOnce(final XQueryContext context, final ContextOrigin origin,
            final Wrap wrap) throws XPathException {
        final int[] asked = {0};
        Expression nested = new LiteralValue(context, new IntegerValue(1)) {
            @Override
            public ContextOrigin contextOrigin() {
                asked[0]++;
                return origin;
            }
        };
        for (int i = 0; i < 16; i++) {
            nested = wrap.apply(nested);
        }
        nested.contextOrigin();
        assertEquals(1, asked[0], "times the innermost expression was asked");
    }

    private static Expression one(final XQueryContext context) {
        return new LiteralValue(context, new IntegerValue(1));
    }

    private static PathExpr path(final XQueryContext context, final Expression step) {
        final PathExpr path = new PathExpr(context);
        path.add(step);
        return path;
    }
}
