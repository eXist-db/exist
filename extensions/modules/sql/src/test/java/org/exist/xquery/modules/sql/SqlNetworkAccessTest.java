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
package org.exist.xquery.modules.sql;

import org.exist.EXistException;
import org.exist.security.Account;
import org.exist.security.AuthenticationException;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.security.internal.aider.GroupAider;
import org.exist.security.internal.aider.UserAider;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.ErrorCodes;
import org.exist.xquery.XPathException;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.ClassRule;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The functions of the sql module connect to another database only for a user who may access the network.
 */
public class SqlNetworkAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String IMPORT = "import module namespace sql = 'http://exist-db.org/xquery/sql'; ";
    private static final String USER = "netuser";
    private static final String MEMBER = "netmember";

    /** accepts and closes connections, and counts them */
    private ServerSocket listener;
    private final AtomicInteger connections = new AtomicInteger();

    @Before
    public void listen() throws IOException {
        listener = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        final Thread acceptor = new Thread(() -> {
            while (!listener.isClosed()) {
                try (final Socket ignored = listener.accept()) {
                    connections.incrementAndGet();
                } catch (final IOException e) {
                    return;
                }
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @After
    public void close() throws IOException {
        listener.close();
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, IMPORT + query, null).getStringValue();
        }
    }

    private static Subject account(final String name, final String... groups) throws EXistException, PermissionDeniedException, AuthenticationException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        if (!pool.getSecurityManager().hasAccount(name)) {
            final Subject dba = pool.getSecurityManager().getSystemSubject();
            try (final DBBroker broker = pool.get(Optional.of(dba))) {
                final Account account = new UserAider(name);
                account.setPassword(name);
                account.addGroup("guest");
                for (final String group : groups) {
                    account.addGroup(group);
                }
                pool.getSecurityManager().addAccount(broker, account);
            }
        }
        return pool.getSecurityManager().authenticate(name, name);
    }

    @BeforeClass
    public static void nameNetworkGroup() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final String group = ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP;
        pool.getConfiguration().setProperty(ExternalAccess.PROPERTY_NETWORK_ACCESS_GROUP, new ExternalAccess.NetworkAccessGroup(group));
        if (!pool.getSecurityManager().hasGroup(group)) {
            try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
                pool.getSecurityManager().addGroup(broker, new GroupAider(group));
            }
        }
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static Subject user() throws Exception {
        return account(USER);
    }

    /** a member of the group which may access the network */
    private static Subject member() throws Exception {
        return account(MEMBER, ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP);
    }

    private void assertDenied(final Subject subject, final String query) {
        final XPathException e = assertThrows(XPathException.class, () -> query(subject, query));
        assertEquals(ErrorCodes.EXXQDY0009, e.getErrorCode());
        assertEquals(NETWORK_ACCESS_DENIED, e.getDetailMessage());
        assertEquals("nothing may be contacted", 0, connections.get());
    }

    private static final String H2 = "sql:get-connection('org.h2.Driver', 'jdbc:h2:mem:network-access', 'sa', 'sa') != 0";
    private static final String POOL = "sql:get-connection-from-pool('pool-1') != 0";

    private String remote() {
        return "sql:get-connection('org.h2.Driver', 'jdbc:h2:tcp://127.0.0.1:" + listener.getLocalPort() + "/mem:x')";
    }

    private String jndi() {
        return "sql:get-jndi-connection('ldap://127.0.0.1:" + listener.getLocalPort() + "/cn=x')";
    }

    @Test
    public void denied() throws Exception {
        for (final Subject subject : new Subject[]{guest(), user()}) {
            assertDenied(subject, remote());
            assertDenied(subject, jndi());
            assertDenied(subject, H2);
            assertDenied(subject, POOL);
        }
    }

    @Test
    public void memberConnects() throws Exception {
        final Subject member = member();
        assertEquals("true", query(member, H2));
        assertEquals("true", query(member, POOL));
        assertThrows(XPathException.class, () -> query(member, remote()));
        assertTrue(connections.get() > 0);
    }
}
