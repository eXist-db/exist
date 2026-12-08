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
package org.exist.http;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.exist.http.servlets.EXistServlet.FeatureEnabled;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.expectLastCall;
import static org.easymock.EasyMock.replay;

/**
 * Who may have the REST server transform a document with a stylesheet is configured with
 * xsl-submission. A Java test, because the answer is an HTTP status; the request is a mock, so
 * that it needs no server.
 */
@RunWith(Parameterized.class)
public class RESTServerStylesheetSubmissionTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @Parameters(name = "xsl-submission {0}, {1}, _xsl={2}: forbidden {3}")
    public static Iterable<Object[]> data() {
        return Arrays.asList(new Object[][] {
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "guest", "/db/style.xsl", true },
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "guest", "yes", true },
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "guest", "no", false },
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "guest", null, false },
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "dba", "/db/style.xsl", false },
                { FeatureEnabled.AUTHENTICATED_USERS_ONLY, "dba", "yes", false },
                { FeatureEnabled.FALSE, "dba", "/db/style.xsl", true },
                { FeatureEnabled.FALSE, "dba", "yes", true },
                { FeatureEnabled.FALSE, "dba", "no", false },
                { FeatureEnabled.FALSE, "guest", null, false },
                { FeatureEnabled.TRUE, "guest", "/db/style.xsl", false },
                { FeatureEnabled.TRUE, "guest", "yes", false },
        });
    }

    @Parameter(0)
    public FeatureEnabled xslSubmission;

    @Parameter(1)
    public String user;

    @Parameter(2)
    public String xsl;

    @Parameter(3)
    public boolean forbidden;

    @Test
    public void stylesheetInRequest() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final RESTServer restServer = new RESTServer(pool, "UTF-8", "UTF-8", false, false, FeatureEnabled.TRUE, FeatureEnabled.TRUE, xslSubmission);

        final HttpServletRequest request = createNiceMock(HttpServletRequest.class);
        expect(request.getParameter("_xsl")).andReturn(xsl).anyTimes();

        final AtomicBoolean rejected = new AtomicBoolean();
        final HttpServletResponse response = createNiceMock(HttpServletResponse.class);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        expectLastCall().andAnswer(() -> {
            rejected.set(true);
            return null;
        }).anyTimes();
        replay(request, response);

        final Subject subject = "dba".equals(user)
                ? pool.getSecurityManager().authenticate("admin", "")
                : pool.getSecurityManager().getGuestSubject();
        try (final DBBroker broker = pool.get(Optional.of(subject));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            try {
                restServer.doGet(broker, transaction, request, response, "/db/no-such-document.xml");
            } catch (final Exception e) {
                // a request which is let through goes on to a document which does not exist
            }
        }

        assertThat(rejected.get()).as("403 Forbidden").isEqualTo(forbidden);
    }
}
