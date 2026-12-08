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

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.expectLastCall;
import static org.easymock.EasyMock.replay;

/**
 * With xquery-submission set to authenticated, the REST server turns away guest, and nobody else.
 * The id of the guest group is the id of the admin account: comparing the id of the user with it
 * turned away admin and let guest through.
 */
public class RESTServerQuerySubmissionTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @Test
    public void guestIsForbidden() throws Exception {
        assertThat(forbidden(FeatureEnabled.AUTHENTICATED_USERS_ONLY, "guest")).isTrue();
    }

    @Test
    public void adminIsNotForbidden() throws Exception {
        assertThat(forbidden(FeatureEnabled.AUTHENTICATED_USERS_ONLY, "admin")).isFalse();
    }

    @Test
    public void enabledForGuest() throws Exception {
        assertThat(forbidden(FeatureEnabled.TRUE, "guest")).isFalse();
    }

    private static boolean forbidden(final FeatureEnabled xquerySubmission, final String user) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final RESTServer restServer = new RESTServer(pool, "UTF-8", "UTF-8", false, false, xquerySubmission, FeatureEnabled.TRUE);

        final HttpServletRequest request = createNiceMock(HttpServletRequest.class);
        expect(request.getParameter("_query")).andReturn("1 + 1").anyTimes();

        final AtomicBoolean rejected = new AtomicBoolean();
        final HttpServletResponse response = createNiceMock(HttpServletResponse.class);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        expectLastCall().andAnswer(() -> {
            rejected.set(true);
            return null;
        }).anyTimes();
        replay(request, response);

        final Subject subject = "admin".equals(user)
                ? pool.getSecurityManager().authenticate("admin", "")
                : pool.getSecurityManager().authenticate("guest", "guest");
        try (final DBBroker broker = pool.get(Optional.of(subject));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            try {
                restServer.doGet(broker, transaction, request, response, "/db");
            } catch (final Exception e) {
                // a request which is let through may fail later on the mock response
            }
        }
        return rejected.get();
    }
}
