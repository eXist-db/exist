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
package org.exist.xquery.functions.fn;

import org.exist.source.Source;
import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.CompiledXQuery;
import org.exist.xquery.ErrorCodes;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * All four regular-expression functions raise FORX0002 when an XPath 4.0 lookaround construct
 * (e.g. (*positive_lookahead:...)) appears in the pattern, saying that it is XPath 4.0 syntax that
 * is not supported yet. fn:matches and fn:analyze-string used to raise XPST0017 for it, and
 * fn:replace and fn:tokenize FORX0002.
 */
public class RegexXPath4NotImplementedTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @Test
    void matchesLookaroundIsAnInvalidPattern() {
        assertInvalidPattern("fn:matches('foobar', '(*positive_lookahead:foo)bar')");
    }

    @Test
    void analyzeStringLookaroundIsAnInvalidPattern() {
        assertInvalidPattern("fn:analyze-string('foobar', '(*positive_lookahead:foo)bar')");
    }

    @Test
    void replaceLookaroundIsAnInvalidPattern() {
        assertInvalidPattern("fn:replace('foobar', '(*positive_lookahead:foo)bar', 'x')");
    }

    @Test
    void tokenizeLookaroundIsAnInvalidPattern() {
        assertInvalidPattern("fn:tokenize('foobar', '(*positive_lookahead:foo)bar')");
    }

    @Test
    void matchesPlainPatternStillWorks() throws Exception {
        assertEquals("true", executeStringValue("fn:matches('foobar', 'foo')"));
    }

    private void assertInvalidPattern(final String query) {
        try {
            executeStringValue(query);
            fail("Expected FORX0002 for XPath 4.0 lookaround");
        } catch (final Exception e) {
            final XPathException xpe = unwrap(e);
            assertNotNull(xpe, "Expected an XPathException, got: " + e);
            assertEquals(ErrorCodes.FORX0002, xpe.getErrorCode());
            assertTrue(xpe.getMessage().contains("XPath 4.0 regular-expression syntax and not supported yet"),
                    "Expected a message naming the XPath 4.0 construct, got: " + xpe.getMessage());
        }
    }

    private static XPathException unwrap(final Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof XPathException xpe) {
                return xpe;
            }
            cur = cur.getCause();
        }
        return null;
    }

    private String executeStringValue(final String query) throws Exception {
        final Source source = new StringSource(query);
        final BrokerPool brokerPool = existEmbeddedServer.getBrokerPool();
        final XQuery xquery = brokerPool.getXQueryService();

        try (final DBBroker broker = brokerPool.get(
                Optional.of(brokerPool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(brokerPool);
            final CompiledXQuery compiled = xquery.compile(context, source);
            return xquery.execute(broker, compiled, null).getStringValue();
        }
    }
}
