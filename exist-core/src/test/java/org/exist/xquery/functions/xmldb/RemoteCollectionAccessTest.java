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
package org.exist.xquery.functions.xmldb;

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
 * The xmldb functions connect to a collection of another server only for a user who may access the network.
 */
public class RemoteCollectionAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String IMPORT = "";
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

    private String remote() {
        return "'xmldb:exist://other@127.0.0.1:" + listener.getLocalPort() + "/exist/xmlrpc/db'";
    }

    private String[] queries() {
        return new String[]{
                "xmldb:get-child-collections(" + remote() + ")",
                "xmldb:collection-available(" + remote() + ")",
                "xmldb:store(" + remote() + ", 'x.xml', <secret/>)",
                "xmldb:login(" + remote() + ", '" + USER + "', '" + USER + "')"
        };
    }

    @Test
    public void denied() throws Exception {
        user();
        for (final String query : queries()) {
            assertDenied(guest(), query);
            assertDenied(user(), query);
        }
    }

    @Test
    public void memberConnects() throws Exception {
        final Subject member = member();
        org.xmldb.api.DatabaseManager.registerDatabase(new org.exist.xmldb.DatabaseImpl());
        // the listener hangs up, which is an error of its own
        assertThrows(XPathException.class, () -> query(member, queries()[0]));
        assertTrue(connections.get() > 0);
    }

    /** what conf.xml advises for an application: a stored query of the group, with the setgid bit */
    @Test
    public void setGidQueryOfTheGroupConnectsForAnybody() throws Exception {
        org.xmldb.api.DatabaseManager.registerDatabase(new org.exist.xmldb.DatabaseImpl());
        final String path = "/db/connect.xq";
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Subject dba = pool.getSecurityManager().getSystemSubject();
        query(dba, "xmldb:store('/db', 'connect.xq', \"" + queries()[0] + "\", 'application/xquery'),"
                + "sm:chgrp(xs:anyURI('" + path + "'), '" + ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP + "'),"
                + "sm:chmod(xs:anyURI('" + path + "'), 'rwxr-xr-x')");
        final XPathException e = assertThrows(XPathException.class, () -> runStored(guest(), path));
        assertEquals(ErrorCodes.EXXQDY0009, e.getErrorCode());
        assertEquals(0, connections.get());

        query(dba, "sm:chmod(xs:anyURI('" + path + "'), 'rwxr-sr-x')");
        // the listener hangs up, which is an error of its own
        assertThrows(XPathException.class, () -> runStored(guest(), path));
        assertTrue(connections.get() > 0);
    }

    private static void runStored(final Subject subject, final String path) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            final org.exist.source.Source source = org.exist.source.SourceFactory.getSource(broker, "", path, false);
            final org.exist.xquery.XQueryContext context = new org.exist.xquery.XQueryContext(pool);
            pool.getXQueryService().execute(broker, pool.getXQueryService().compile(context, source), null);
        }
    }

    @Test
    public void localCollectionNeedsNoNetwork() throws Exception {
        assertEquals("true", query(guest(), "xmldb:collection-available('/db') and xmldb:collection-available('xmldb:exist:///db')"));
    }
}
