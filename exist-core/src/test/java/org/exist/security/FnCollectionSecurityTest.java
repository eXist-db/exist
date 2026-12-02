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
package org.exist.security;

import org.exist.EXistException;
import org.exist.collections.Collection;
import org.exist.collections.triggers.TriggerException;
import org.exist.security.internal.aider.ACEAider;
import org.exist.security.internal.aider.GroupAider;
import org.exist.security.internal.aider.UserAider;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.LockException;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.util.SyntaxException;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQuery;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.util.Optional;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.exist.xmldb.XmldbURI.ROOT_COLLECTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
public class FnCollectionSecurityTest {

    private static final String TEST_USER_1 = "docTestUser1";

    private static final String TEST_COLLECTION_ALL = "/db/all";
    private static final String TEST_COLLECTION_SYSTEM_ONLY = "/db/system-only";

    private static final String TEST_COLLECTION_1 = "/db/fnCollectionSecurityTest1";
    private static final String TEST_SUB_COLLECTION_1 = TEST_COLLECTION_1 + "/child1";
    private static final String TEST_SUB_COLLECTION_1_1 = TEST_SUB_COLLECTION_1 + "/child1_1";

    private static final String TEST_COLLECTION_2 = "/db/fnCollectionSecurityTest2";
    private static final String TEST_SUB_COLLECTION_2 = TEST_COLLECTION_2 + "/child2";
    private static final String TEST_SUB_COLLECTION_2_2 = TEST_SUB_COLLECTION_2 + "/child2_2";

    private static final String TEST_COLLECTION_3 = "/db/fnCollectionSecurityTest3";
    private static final String TEST_SUB_COLLECTION_3_OPEN = TEST_COLLECTION_3 + "/open";
    private static final String TEST_SUB_COLLECTION_3_CLOSED = TEST_COLLECTION_3 + "/closed";
    private static final String TEST_SUB_COLLECTION_3_CLOSED_OPEN = TEST_SUB_COLLECTION_3_CLOSED + "/open";
    private static final String TEST_SUB_COLLECTION_3_DENIED = TEST_COLLECTION_3 + "/denied";
    private static final String TEST_SUB_COLLECTION_3_DENIED_OPEN = TEST_SUB_COLLECTION_3_DENIED + "/open";

    @RegisterExtension
    public static final ExistEmbeddedServer server = new ExistEmbeddedServer(true, true);

    /**
     * Sets up the database like:
     *
     *  /db/all                                  system:dba rwxrwxrwx
     *  /db/system-only                          system:dba rwx------
     *
     *  /db/fnDocSecurityTest1                   system:dba rwxr-xr--
     *  /db/fnDocSecurityTest1/child1            system:dba rwxrwxrwx
     *  /db/fnDocSecurityTest1/child1/child1_1   system:dba rwxrwxrwx
     *
     *  /db/fnDocSecurityTest2                   system:dba rwxr-xr-x+ (acl=[DENIED USER docTestUser1 "r-x"])
     *  /db/fnDocSecurityTest2/child2            system:dba rwxrwxrwx
     *  /db/fnDocSecurityTest2/child2/child2_2   system:dba rwxrwxrwx
     *
     *  /db/fnCollectionSecurityTest3                system:dba rwxrwxrwx, with doc.xml
     *  /db/fnCollectionSecurityTest3/open           system:dba rwxrwxrwx, with doc.xml
     *  /db/fnCollectionSecurityTest3/closed         system:dba rwxr-xr--, with doc.xml
     *  /db/fnCollectionSecurityTest3/closed/open    system:dba rwxrwxrwx, with doc.xml
     *  /db/fnCollectionSecurityTest3/denied         system:dba rwxr-xr-x+ (acl=[DENIED USER docTestUser1 "r-x"]), with doc.xml
     *  /db/fnCollectionSecurityTest3/denied/open    system:dba rwxrwxrwx, with doc.xml
     *
     * Creates a new user: docTestUser1
     */
    @BeforeAll
    static void setup() throws EXistException, PermissionDeniedException, SyntaxException, IOException, SAXException, LockException {

        // as system user
        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        try (final DBBroker broker = pool.get(Optional.of(securityManager.getSystemSubject()));
                final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            createUser(securityManager, broker, TEST_USER_1);

            // create /db/all.xml
            createCollection(broker, transaction, TEST_COLLECTION_ALL, "rwxrwxrwx");

            // create /db/system-only.xml
            createCollection(broker, transaction, TEST_COLLECTION_SYSTEM_ONLY, "rwx------");

            // create /db/fnCollectionSecurityTest1...
            createCollection(broker, transaction, TEST_COLLECTION_1, "rwxr-xr--");
            createCollection(broker, transaction, TEST_SUB_COLLECTION_1, "rwxrwxrwx");
            createCollection(broker, transaction, TEST_SUB_COLLECTION_1_1, "rwxrwxrwx");

            // create /db/fnDocSecurityTest2...
            final ACEAider ace = new ACEAider(ACLPermission.ACE_ACCESS_TYPE.DENIED, ACLPermission.ACE_TARGET.USER, TEST_USER_1, SimpleACLPermission.aceSimpleSymbolicModeToInt("r-x"));
            createCollection(broker, transaction, TEST_COLLECTION_2, "rwxr-xr-x", ace);
            createCollection(broker, transaction, TEST_SUB_COLLECTION_2, "rwxrwxrwx");
            createCollection(broker, transaction, TEST_SUB_COLLECTION_2_2, "rwxrwxrwx");

            // create /db/fnCollectionSecurityTest3...
            createCollectionWithDocument(broker, transaction, TEST_COLLECTION_3, "rwxrwxrwx");
            createCollectionWithDocument(broker, transaction, TEST_SUB_COLLECTION_3_OPEN, "rwxrwxrwx");
            createCollectionWithDocument(broker, transaction, TEST_SUB_COLLECTION_3_CLOSED, "rwxr-xr--");
            createCollectionWithDocument(broker, transaction, TEST_SUB_COLLECTION_3_CLOSED_OPEN, "rwxrwxrwx");
            createCollectionWithDocument(broker, transaction, TEST_SUB_COLLECTION_3_DENIED, "rwxr-xr-x", ace);
            createCollectionWithDocument(broker, transaction, TEST_SUB_COLLECTION_3_DENIED_OPEN, "rwxrwxrwx");

            transaction.commit();
        }
    }

    @Test
    void canAccessRoot() throws EXistException, AuthenticationException, PermissionDeniedException, XPathException, IOException, SAXException {
        // as docTestUser1 user
        final String query = "fn:collection('" + ROOT_COLLECTION + "')";

        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);

        try (final DBBroker broker = pool.get(Optional.of(testUser1));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            final XQuery xqueryService = pool.getXQueryService();
            final Sequence result = xqueryService.execute(broker, query, null);

            transaction.commit();
        }
    }

    @Test
    void canAccessCollection() throws EXistException, AuthenticationException, PermissionDeniedException, XPathException, IOException, SAXException {
        // as docTestUser1 user
        final String query = "fn:collection('" + TEST_COLLECTION_ALL + "')";

        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);

        try (final DBBroker broker = pool.get(Optional.of(testUser1));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            final XQuery xqueryService = pool.getXQueryService();
            final Sequence result = xqueryService.execute(broker, query, null);

            transaction.commit();
        }
    }

    @Test
    void cannotAccessRestrictedCollection() throws EXistException, AuthenticationException, XPathException, IOException, SAXException {
        final String query = "fn:collection('" + TEST_COLLECTION_SYSTEM_ONLY + "')";
        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);
        assertThrows(PermissionDeniedException.class, () -> {

            try (final DBBroker broker = pool.get(Optional.of(testUser1));
                 final Txn transaction = pool.getTransactionManager().beginTransaction()) {
                final XQuery xqueryService = pool.getXQueryService();
                final Sequence result = xqueryService.execute(broker, query, null);
                fail("Expected PermissionDeniedException via XPathException");

                transaction.commit();
            } catch (final XPathException e) {
                if (e.getCause() != null && e.getCause() instanceof PermissionDeniedException) {
                    throw (PermissionDeniedException) e.getCause();
                } else {
                    throw e;
                }
            }
        });
    }

    @Test
    void cannotAccessCollectionInCollectionHierarchyWithDeniedExecute() throws EXistException, AuthenticationException, XPathException {
        final String query = "fn:collection('" + TEST_SUB_COLLECTION_1_1 + "')";
        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);
        assertThrows(PermissionDeniedException.class, () -> {

            try (final DBBroker broker = pool.get(Optional.of(testUser1));
                 final Txn transaction = pool.getTransactionManager().beginTransaction()) {
                final XQuery xqueryService = pool.getXQueryService();
                final Sequence result = xqueryService.execute(broker, query, null);
                fail("Expected PermissionDeniedException via XPathException");

                transaction.commit();
            } catch (final XPathException e) {
                if (e.getCause() != null && e.getCause() instanceof PermissionDeniedException) {
                    throw (PermissionDeniedException) e.getCause();
                } else {
                    throw e;
                }
            }
        });
    }

    @Test
    void cannotAccessCollectionInCollectionHierarchyWithDeniedReadAndExecuteAce() throws EXistException, AuthenticationException, XPathException {
        final String query = "fn:collection('" + TEST_SUB_COLLECTION_2_2 + "')";
        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);
        assertThrows(PermissionDeniedException.class, () -> {

            try (final DBBroker broker = pool.get(Optional.of(testUser1));
                 final Txn transaction = pool.getTransactionManager().beginTransaction()) {
                final XQuery xqueryService = pool.getXQueryService();
                final Sequence result = xqueryService.execute(broker, query, null);
                fail("Expected PermissionDeniedException via XPathException");

                transaction.commit();
            } catch (final XPathException e) {
                if (e.getCause() != null && e.getCause() instanceof PermissionDeniedException) {
                    throw (PermissionDeniedException) e.getCause();
                } else {
                    throw e;
                }
            }
        });
    }

    /**
     * A traversal checks each sub-collection it opens: one the user can't enter is skipped, with all of its
     * sub-collections, however open they are.
     */
    @Test
    void collectionSkipsSubCollectionsWithoutExecute() throws EXistException, AuthenticationException, PermissionDeniedException, XPathException {
        final String query = "for $doc in fn:collection('" + TEST_COLLECTION_3 + "') order by util:collection-name($doc) return util:collection-name($doc)";
        final BrokerPool pool = server.getBrokerPool();
        final SecurityManager securityManager = pool.getSecurityManager();
        final Subject testUser1 = securityManager.authenticate(TEST_USER_1, TEST_USER_1);

        try (final DBBroker broker = pool.get(Optional.of(testUser1));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            final XQuery xqueryService = pool.getXQueryService();
            final Sequence result = xqueryService.execute(broker, query, null);
            assertEquals(2, result.getItemCount());
            assertEquals(TEST_COLLECTION_3, result.itemAt(0).getStringValue());
            assertEquals(TEST_SUB_COLLECTION_3_OPEN, result.itemAt(1).getStringValue());

            transaction.commit();
        }
    }

    private static void createUser(final SecurityManager securityManager, final DBBroker broker, final String username) throws PermissionDeniedException, EXistException {
        final UserAider user = new UserAider(username);
        user.setPassword(username);

        Group group = new GroupAider(username);
        group.setMetadataValue(EXistSchemaType.DESCRIPTION, "Personal group for " + username);
        group.addManager(user);
        securityManager.addGroup(broker, group);

        // add the personal group as the primary group
        user.addGroup(username);

        securityManager.addAccount(user);

        // add the new account as a manager of their personal group
        group = securityManager.getGroup(username);
        group.addManager(securityManager.getAccount(username));
        securityManager.updateGroup(group);
    }

    private static void createCollectionWithDocument(final DBBroker broker, final Txn transaction, final String collectionUri, final String modeStr, final ACEAider... aces) throws PermissionDeniedException, IOException, TriggerException, SyntaxException, EXistException, SAXException, LockException {
        createCollection(broker, transaction, collectionUri, modeStr, aces);
        try (final Collection collection = broker.openCollection(XmldbURI.create(collectionUri), LockMode.WRITE_LOCK)) {
            broker.storeDocument(transaction, XmldbURI.create("doc.xml"), new StringInputSource("<doc/>"), MimeType.XML_TYPE, collection);
        }
    }

    private static void createCollection(final DBBroker broker, final Txn transaction, final String collectionUri, final String modeStr, final ACEAider... aces) throws PermissionDeniedException, IOException, TriggerException, SyntaxException {
        try (final Collection collection = broker.getOrCreateCollection(transaction, XmldbURI.create(collectionUri))) {
            final Permission permissions = collection.getPermissions();
            permissions.setMode(modeStr);
            if (permissions instanceof SimpleACLPermission aclPermissions) {
                for (final ACEAider ace : aces) {
                    aclPermissions.addACE(
                            ace.getAccessType(),
                            ace.getTarget(),
                            ace.getWho(),
                            ace.getMode()
                    );
                }
            }
            broker.saveCollection(transaction, collection);
        }
    }
}
