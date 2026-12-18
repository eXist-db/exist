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
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code xmldb:login} switches the user for the rest of the query, also when it is called in a run of a statically
 * called tail-recursive function, which is deferred and run by the trampoline of the enclosing call. Releasing the
 * state of such a run when it ends would switch back to the previous user too early.
 */
public class LoginInStaticRecursionTest {

    private static final String USER = "static-recursion-login";
    private static final String PASSWORD = "static-recursion-login";
    private static final String COLLECTION = "/db/static-recursion-login";

    @RegisterExtension
    public final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @BeforeEach
    public void setUp() throws EXistException, PermissionDeniedException, XPathException {
        execute(systemSubject(), """
                if (sm:user-exists('%1$s')) then () else sm:create-account('%1$s', '%2$s', ()),
                let $collection := xmldb:create-collection('/db', 'static-recursion-login')
                let $document := xmldb:store($collection, 'secret.xml', <secret/>)
                return (
                    sm:chown(xs:anyURI($collection), '%1$s'),
                    sm:chmod(xs:anyURI($collection), 'rwx------'),
                    sm:chown(xs:anyURI($document), '%1$s'),
                    sm:chmod(xs:anyURI($document), 'rw-------')
                )""".formatted(USER, PASSWORD));
    }

    @Test
    void loginInATailRecursiveFunctionLastsForTheRestOfTheQuery()
            throws EXistException, PermissionDeniedException, XPathException {
        final Sequence result = execute(guestSubject(), """
                declare function local:login-after($n as xs:integer) as xs:boolean {
                    if ($n eq 0) then xmldb:login('/db', '%s', '%s')
                    else local:login-after($n - 1)
                };
                local:login-after(5), count(collection('%s')/secret)""".formatted(USER, PASSWORD, COLLECTION));
        assertEquals(2, result.getItemCount());
        assertEquals("true", result.itemAt(0).getStringValue());
        assertEquals("1", result.itemAt(1).getStringValue());
    }

    /**
     * The guest may not read the collection without logging in.
     */
    @Test
    void guestMayNotReadTheCollection() throws EXistException, PermissionDeniedException {
        final XPathException e = assertThrows(XPathException.class,
                () -> execute(guestSubject(), "count(collection('" + COLLECTION + "')/secret)"));
        assertEquals(ErrorCodes.FODC0002, e.getErrorCode());
    }

    private Subject systemSubject() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private Subject guestSubject() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private Sequence execute(final Subject subject, final String query)
            throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, query, null);
        }
    }
}
