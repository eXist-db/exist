/*
 * Copyright (C) 2014, Evolved Binary Ltd
 *
 * This file was originally ported from FusionDB to eXist-db by
 * Evolved Binary, for the benefit of the eXist-db Open Source community.
 * Only the ported code as it appears in this file, at the time that
 * it was contributed to eXist-db, was re-licensed under The GNU
 * Lesser General Public License v2.1 only for use in eXist-db.
 *
 * This license grant applies only to a snapshot of the code as it
 * appeared when ported, it does not offer or infer any rights to either
 * updates of this source code or access to the original source code.
 *
 * The GNU Lesser General Public License v2.1 only license follows.
 *
 * ---------------------------------------------------------------------
 *
 * Copyright (C) 2014, Evolved Binary Ltd
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; version 2.1.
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

import com.evolvedbinary.j8fu.function.Function2E;
import com.evolvedbinary.j8fu.tuple.Tuple2;
import org.exist.EXistException;
import org.exist.collections.Collection;
import org.exist.collections.triggers.TriggerException;
import org.exist.security.PermissionDeniedException;
import org.exist.source.Source;
import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.XQueryPool;
import org.exist.storage.lock.Lock;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.LockException;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.ErrorCodes.ErrorCode;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.StringValue;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.builder.Input;
import org.xmlunit.diff.Diff;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.extension.RegisterExtension;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static com.evolvedbinary.j8fu.tuple.Tuple.Tuple;

/**
 * @author <a href="mailto:adam@evolvedbinary.com">Adam Retter</a>
 */
public class ImportModuleTest {

    @RegisterExtension
    public final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    /**
     * Checks that the prefix part of an `import module` statement cannot be the value "xml".
     */
    @Test
    void prefixXml() throws SAXException, PermissionDeniedException, IOException, LockException, EXistException {
        final ErrorCode errorCode = prefixNot("xml");
        assertEquals(ErrorCodes.XQST0070, errorCode);
    }

    /**
     * Checks that the prefix part of an `import module` statement cannot be the value "xmlns".
     */
    @Test
    void prefixXmlNs() throws SAXException, PermissionDeniedException, IOException, LockException, EXistException {
        final ErrorCode errorCode = prefixNot("xmlns");
        assertEquals(ErrorCodes.XQST0070, errorCode);
    }

    /**
     * Executes an XQuery that imports a module with a specific prefix.
     *
     * @param prefix the prefix to use in the `import module` statement.
     *
     * @return the error code from executing the query, or null if there was no error.
     */
    private @Nullable ErrorCode prefixNot(final String prefix) throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                "import module namespace " + prefix + " = \"http://example.com/impl\" at \"xmldb:exist:///db/impl1.xqm\";\n" +
                "<result>\n" +
                "    <impl1>{" + prefix + ":f1(\"to impl1\")}</impl1>" +
                "</result>\n";

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db", Tuple("impl1.xqm", module));

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                return null;

            } catch (final XPathException e) {
                transaction.commit();

                return e.getErrorCode();
            }
        }
    }

    /**
     * Checks that XQST0033 is raised if the prefix part of an `import module` statement is the same as the prefix
     * of another `import module` statement within the same module.
     */
    @Test
    void prefixSameAsOtherImport() throws EXistException, IOException, SAXException, PermissionDeniedException, LockException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string, $b as xs:string) as xs:string {
                    fn:concat($a, ' ', $b)
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl2.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                    <impl2>{impl:f1("to", "impl1")}</impl2>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0033");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0033, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0033 is raised if the prefix part of an `import module` statement is the same as the prefix
     * of a namespace declaration within the same module.
     */
    @Test
    void prefixSameAsOtherNamespaceDeclaration() throws EXistException, IOException, SAXException, PermissionDeniedException, LockException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                declare namespace impl = "http://example.com/impl";
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db", Tuple("impl1.xqm", module));

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0033");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0033, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0033 is raised if the prefix part of an `import module` statement is the same as the prefix
     * of the library module in which it resides.
     */
    @Test
    void prefixSameAsModuleDeclaration() throws EXistException, IOException, SAXException, PermissionDeniedException, LockException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl2.xqm";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string, $b as xs:string) as xs:string {
                    fn:concat($a, ' ', $b)
                };
                """;

        final String query =
                """
                declare namespace impl = "http://example.com/impl";
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0033");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0033, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0088 is raised if the namespace part of an `import module` statement is empty.
     */
    @Test
    void emptyNamespace() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db", Tuple("impl1.xqm", module));

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0088");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0088, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0047 is raised if the namespace part of an `import module` statement is the same as the namespace
     * of another `import module` statement within the same module.
     */
    @Test
    void namespaceSameAsOtherImport() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string, $b as xs:string) as xs:string {
                    fn:concat($a, ' ', $b)
                };
                """;

        final String query =
                """
                import module namespace impl1 = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm";
                import module namespace impl2 = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl2.xqm";
                <result>
                    <impl1>{impl1:f1("to impl1")}</impl1>\
                    <impl2>{impl2:f1("to", "impl2")}</impl2>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0047");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0047, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0059 is raised if the module to be imported cannot be found (when there is a location hint).
     */
    @Test
    void noSuchModuleWithLocationHint() throws EXistException, IOException, PermissionDeniedException {
        final String query =
                """
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0059");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0059, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0059 is raised if the module to be imported cannot be found (when there is no location hint).
     */
    @Test
    void noSuchModuleWithoutLocationHint() throws EXistException, IOException, PermissionDeniedException {
        final String query =
                """
                import module namespace impl = "http://example.com/impl";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0059");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0059, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0034 is raised if two modules contain a function of the same name and arity.
     */
    @Test
    void functionSameAsOtherModule() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                    <impl2>{impl:f1("to impl1")}</impl2>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0034");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0034, e.getErrorCode());
                assertTrue(e.getMessage().contains("{http://example.com/impl}f1#1"));
            }
        }
    }

    /**
     * Checks that XQST0034 is raised if a main module contains two functions of the same name and arity.
     */
    @Test
    void functionDuplicateInMainModule() throws EXistException, IOException, PermissionDeniedException, LockException, TriggerException, XPathException {
        final String query =
                        """
                        declare function local:f1($a as xs:string) as xs:string {
                            <first>{$a}</first>
                        };
                        
                        declare function local:f1($a as xs:string) as xs:string {
                            <second>{$a}</second>
                        };
                        
                        <result>
                            <impl1>{local:f1("to impl1")}</impl1>\
                            <impl2>{local:f1("to impl1")}</impl2>\
                        </result>
                        """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0034");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0034, e.getErrorCode());
                assertTrue(e.getMessage().contains("{http://www.w3.org/2005/xquery-local-functions}f1#1"));
            }
        }
    }

    /**
     * Checks that XQST0034 is raised if a main module contains two functions of the same name and arity.
     */
    @Test
    void functionDuplicateNsInMainModule() throws EXistException, IOException, PermissionDeniedException, LockException, TriggerException, XPathException {
        final String query =
                """
                declare namespace ns1 = 'http://ns1';
                declare namespace ns12 = 'http://ns1';
                
                declare function ns1:f1($a as xs:string) as xs:string {
                    <first>{$a}</first>
                };
                
                declare function ns12:f1($a as xs:string) as xs:string {
                    <second>{$a}</second>
                };
                
                <result>
                    <impl1>{ns1:f1("to impl1")}</impl1>\
                    <impl2>{ns12:f1("to impl1")}</impl2>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0034");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0034, e.getErrorCode());
                assertTrue(e.getMessage().contains("{http://ns1}f1#1"));
            }
        }
    }

    /**
     * Checks that XQST0034 is raised if an imported module and the importing module contain a function of the same name and arity.
     */
    @Test
    void functionSameAsImportingModule() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0034");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0034, e.getErrorCode());
                assertTrue(e.getMessage().contains("{http://example.com/impl}f1#1"));
            }
        }
    }

    /**
     * Checks that XQST0049 is raised if two modules contain a variable of the same name.
     */
    @Test
    void variableSameAsOtherModule() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:f1 := "impl1";
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:f1 := "impl2";
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm";
                <result>
                    <impl1>{$impl:f1}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0049");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0049, e.getErrorCode());
            }
        }
    }

    /**
     * Checks that XQST0049 is raised if an imported module and the importing module contain a variable of the same name.
     */
    @Test
    void variableSameAsImportingModule() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:f1 := "impl1";
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare variable $impl:f1 := "this";
                <result>
                    <impl1>{$impl:f1}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0049");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0049, e.getErrorCode());
            }
        }
    }

    /**
     * Imports a single XQuery Library Module containing functions into a target namespace.
     */
    @Test
    void functionsSingleLocationHint() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString("<result><impl1>to impl1</impl1></result>").build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Imports multiple XQuery Library Modules containing functions into the same target namespace.
     */
    @Test
    void functionsCompositeFromMultipleLocationHints() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f1($a as xs:string, $b as xs:string) as xs:string {
                    fn:concat($a, ' ', $b)
                };
                """;

        final String module3 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare function impl:f2($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm", "xmldb:exist:///db/impl3.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                    <impl2>{impl:f1("to", "impl2")}</impl2>\
                    <impl3>{impl:f2("to impl3")}</impl3>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                            "<impl1>to impl1</impl1>" +
                            "<impl2>to impl2</impl2>" +
                            "<impl3>to impl3</impl3>" +
                        "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Imports multiple XQuery Library Modules containing functions into the same target namespace.
     */
    @Test
    void functionsCompositeFromMultipleLocationHintsWithDifferingPrefixes() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl1 = "http://example.com/impl";
                declare function impl1:f1($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl2 = "http://example.com/impl";
                declare function impl2:f1($a as xs:string, $b as xs:string) as xs:string {
                    fn:concat($a, ' ', $b)
                };
                """;

        final String module3 =
                """
                xquery version "1.0";
                module namespace impl3 = "http://example.com/impl";
                declare function impl3:f2($a as xs:string) as xs:string {
                    $a
                };
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm", "xmldb:exist:///db/impl3.xqm";
                <result>
                    <impl1>{impl:f1("to impl1")}</impl1>\
                    <impl2>{impl:f1("to", "impl2")}</impl2>\
                    <impl3>{impl:f2("to impl3")}</impl3>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                            "<impl1>to impl1</impl1>" +
                            "<impl2>to impl2</impl2>" +
                            "<impl3>to impl3</impl3>" +
                        "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Imports a single XQuery Library Module containing variables into a target namespace.
     */
    @Test
    void variablesSingleLocationHint() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:v1 := "impl1";
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl" at "xmldb:exist:///db/impl1.xqm";
                <result>
                    <impl1>{$impl:v1}</impl1>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store module
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString("<result><impl1>impl1</impl1></result>").build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    @Test
    void importedVariablesSeeTheDeclaredContextItem() throws EXistException, IOException, PermissionDeniedException,
            LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("declared.xqm", """
                declare variable $m:size := count($m:root/item);
                declare variable $m:root := .;
                """, """
                declare context item := <list><item/><item/></list>;
                $m:size
                """);
        assertEquals(List.of("2", "2"), results);
    }

    @Test
    void arithmeticOperandTypeDoesNotEvaluateAnImportedVariable() throws EXistException, IOException,
            PermissionDeniedException, LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("size.xqm", """
                declare variable $m:size := count(./item);
                """, """
                declare context item := <list><item/><item/></list>;
                $m:size + 1
                """);
        assertEquals(List.of("3", "3"), results);
    }

    @Test
    void compileTimeFunctionNameCanUseAnImportedVariable() throws EXistException, IOException,
            PermissionDeniedException, LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("handler.xqm", """
                declare variable $m:handler := "m:run";
                declare function m:run($x) { $x };
                """, """
                util:call(util:function(xs:QName($m:handler), 1), "x")
                """);
        assertEquals(List.of("x", "x"), results);
    }

    @Test
    void nestedEvaluationRestoresTheImportedModulesContextItem() throws EXistException, IOException,
            PermissionDeniedException, LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("nested-focus.xqm", """
                declare variable $m:v := .;
                declare function m:getv() { $m:v };
                """, """
                declare context item := <a>outer</a>;
                declare function local:f() { m:getv() };
                string-join((<b>inner</b>/util:eval("1"), string(local:f())), "|")
                """);
        assertEquals(List.of("1|outer", "1|outer"), results);
    }

    @Test
    void compileTimeFunctionLookupDoesNotCacheTheInitialContext() throws EXistException, IOException,
            PermissionDeniedException, LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("lookup.xqm", """
                declare variable $m:initial := .;
                declare variable $m:handler := ($m:initial, "m:run")[last()];
                declare function m:run($x) { $x };
                """, """
                declare context item := <a>outer</a>;
                string-join((util:call(util:function(xs:QName($m:handler), 1), "x"), string($m:initial)), "|")
                """);
        assertEquals(List.of("x|outer", "x|outer"), results);
    }

    @Test
    void failedNestedEvaluationRestoresTheImportedModulesContextItem() throws EXistException, IOException,
            PermissionDeniedException, LockException, SAXException, XPathException {
        final List<String> results = runWithImportedVariableTwice("nested-error.xqm", """
                declare variable $m:v := .;
                declare function m:getv() { $m:v };
                """, """
                declare context item := <a>outer</a>;
                declare function local:f() { m:getv() };
                let $result := try { <b>inner</b>/util:eval("error()") } catch * { "caught" }
                return string-join(($result, string(local:f())), "|")
                """);
        assertEquals(List.of("caught|outer", "caught|outer"), results);
    }

    private List<String> runWithImportedVariableTwice(final String file, final String declarations, final String body)
            throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module = "module namespace m = 'urn:initial';\n" + declarations;
        final Source query = new StringSource("""
                import module namespace m = "urn:initial" at "xmldb:exist:///db/%s";
                declare option exist:optimize "enable=no";
                %s
                """.formatted(file, body));

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            storeModules(broker, transaction, "/db", Tuple(file, module));
            final List<String> results = new ArrayList<>(2);
            // Exercise both the initial compilation and reuse from the query pool.
            for (int i = 0; i < 2; i++) {
                final Sequence result = withCompiledQuery(broker, query, compiled -> executeQuery(broker, compiled));
                results.add(result.getStringValue());
            }
            transaction.commit();
            return results;
        }
    }

    @Test
    void importedVariableUsesInitialFocusOnReuse() throws EXistException, IOException, PermissionDeniedException,
            LockException, SAXException, XPathException {
        final String module = """
                module namespace m = "urn:focus";
                declare variable $m:initial := (., position(), last());
                declare function m:read() {
                    ("x", "y") ! (if (position() eq 2) then ($m:initial, ., position(), last()) else ())
                };
                """;
        final Source query = new StringSource("""
                import module namespace m = "urn:focus" at "xmldb:exist:///db/focus.xqm";
                declare option exist:optimize "enable=no";
                string-join(m:read(), "|")
                """);

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            storeModules(broker, transaction, "/db", Tuple("focus.xqm", module));
            for (final String value : new String[]{"first", "second"}) {
                final Sequence result = withCompiledQuery(broker, query, compiled ->
                        pool.getXQueryService().execute(broker, compiled, new StringValue(value)));
                assertEquals(value + "|1|1|y|2|2", result.getStringValue());
            }
            transaction.commit();
        }
    }

    /**
     * Imports multiple XQuery Library Modules containing variables into the same target namespace.
     */
    @Test
    void variablesCompositeFromMultipleLocationHints() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:v1 := "impl1";
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:v2 := "impl2";
                """;

        final String module3 =
                """
                xquery version "1.0";
                module namespace impl = "http://example.com/impl";
                declare variable $impl:v3 := "impl3";
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm", "xmldb:exist:///db/impl3.xqm";
                <result>
                    <impl1>{$impl:v1}</impl1>\
                    <impl2>{$impl:v2}</impl2>\
                    <impl3>{$impl:v3}</impl3>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                            "<impl1>impl1</impl1>" +
                            "<impl2>impl2</impl2>" +
                            "<impl3>impl3</impl3>" +
                        "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Imports multiple XQuery Library Modules into the same target namespace.
     */
    @Test
    void variablesCompositeFromMultipleLocationHintsWithDifferingPrefixes() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl1 = "http://example.com/impl";
                declare variable $impl1:v1 := "impl1";
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl2 = "http://example.com/impl";
                declare variable $impl2:v2 := "impl2";
                """;

        final String module3 =
                """
                xquery version "1.0";
                module namespace impl3 = "http://example.com/impl";
                declare variable $impl3:v3 := "impl3";
                """;

        final String query =
                """
                import module namespace impl = "http://example.com/impl"\
                        at "xmldb:exist:///db/impl1.xqm", "xmldb:exist:///db/impl2.xqm", "xmldb:exist:///db/impl3.xqm";
                <result>
                    <impl1>{$impl:v1}</impl1>\
                    <impl2>{$impl:v2}</impl2>\
                    <impl3>{$impl:v3}</impl3>\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element)contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                            "<impl1>impl1</impl1>" +
                            "<impl2>impl2</impl2>" +
                            "<impl3>impl3</impl3>" +
                        "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    @Test
    void variablesBetweenModules() throws EXistException, PermissionDeniedException, IOException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace mod1 = "http://example.com/mod1";
                declare variable $mod1:var1 := "mod1 var1";
                declare function mod1:test() {
                    <function name="mod1:test">
                        <variable name="mod1:var1">{$mod1:var1}</variable>
                    </function>
                };\
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace mod2 = "http://example.com/mod2";
                declare variable $mod2:var1 := "mod2 var1";
                import module namespace mod1 = "http://example.com/mod1" at "xmldb:exist:///db/mod1.xqm";
                declare function mod2:test() {
                    <function name="mod2:test">
                        <variable name="mod2:var1">{$mod2:var1}</variable>
                        { mod1:test() }
                        <variable name="mod1:var1">{$mod1:var1}</variable>
                    </function>
                };\
                """;

        final String query =
                """
                xquery version "1.0";
                 import module namespace mod2 = 'http://example.com/mod2' at 'xmldb:exist:///db/mod2.xqm';
                <result>
                    {mod2:test()}
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("mod1.xqm", module1),
                    Tuple("mod2.xqm", module2)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element) contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                        "<function name=\"mod2:test\">" +
                            "<variable name=\"mod2:var1\">mod2 var1</variable>" +
                            "<function name=\"mod1:test\">" +
                                "<variable name=\"mod1:var1\">mod1 var1</variable>" +
                            "</function>" +
                            "<variable name=\"mod1:var1\">mod1 var1</variable>" +
                       "</function>" +
                    "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Check that for XQuery 1.0. eXist-db raises XQTS0093 error when there exists a sequence of library modules MM -> LM1 -> LM2 -> LM1.
     *
     * See issue <a href="https://github.com/eXist-db/exist/pull/4996">#4996</a>.
     * See the XQuery 1.0 spec. section: <a href="https://www.w3.org/TR/2010/REC-xquery-20101214/#id-module-import">4.11 Module Import</a>
     */
    @Test
    void xq10CyclicTwoLibraryModules() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl1 = "http://example.com/impl1";
                import module namespace impl2 = "http://example.com/impl2"\
                        at "xmldb:exist:///db/impl2.xqm";
                declare function impl1:f1($a as xs:string) {
                    <impl1>{$a}</impl1>
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl2 = "http://example.com/impl2";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare function impl2:f1($a as xs:string) as xs:string {
                    <impl2>{$a}</impl2>
                };
                """;

        final String query =
                """
                xquery version "1.0";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                <result>
                    {impl1:f1("from main")}\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0093");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0093, e.getErrorCode());
            }
        }
    }

    /**
     * Check that for XQuery 3.1 eXist-db executes the query even when there exists a sequence of library modules MM -> LM1 -> LM2 -> LM1.
     *
     * See issue <a href="https://github.com/eXist-db/exist/pull/4996">#4996</a>.
     * See the XQuery 3.1 spec. section: <a href="https://www.w3.org/TR/xquery-31/#id-module-handling-cycles">4.12.4 Cycles</a>
     */
    @Test
    void xq31CyclicTwoLibraryModules() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "3.1";
                module namespace impl1 = "http://example.com/impl1";
                import module namespace impl2 = "http://example.com/impl2"\
                        at "xmldb:exist:///db/impl2.xqm";
                declare function impl1:f1($a as xs:string) {
                    <impl1>{$a}</impl1>
                };
                """;

        final String module2 =
                """
                xquery version "3.1";
                module namespace impl2 = "http://example.com/impl2";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare function impl2:f1($a as xs:string) as xs:string {
                    <impl2>{$a}</impl2>
                };
                """;

        final String query =
                """
                xquery version "3.1";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                <result>
                    {impl1:f1("from main")}\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element) contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                      "<impl1>from main</impl1>" +
                    "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    /**
     * Check that for XQuery 1.0. eXist-db raises XQTS0093 error when there exists a sequence of library modules MM -> LM1 -> LM2 -> LM3 -> LM1.
     *
     * See issue <a href="https://github.com/eXist-db/exist/pull/4996">#4996</a>.
     * See the XQuery 1.0 spec. section: <a href="https://www.w3.org/TR/2010/REC-xquery-20101214/#id-module-import">4.11 Module Import</a>
     */
    @Test
    void xq10CyclicThreeLibraryModules() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException {
        final String module1 =
                """
                xquery version "1.0";
                module namespace impl1 = "http://example.com/impl1";
                import module namespace impl2 = "http://example.com/impl2"\
                        at "xmldb:exist:///db/impl2.xqm";
                declare function impl1:f1($a as xs:string) {
                    <impl1>{$a}</impl1>
                };
                """;

        final String module2 =
                """
                xquery version "1.0";
                module namespace impl2 = "http://example.com/impl2";
                import module namespace impl3 = "http://example.com/impl3"\
                        at "xmldb:exist:///db/impl3.xqm";
                declare function impl2:f1($a as xs:string) {
                    <impl2>{$a}</impl2>
                };
                """;

        final String module3 =
                """
                xquery version "1.0";
                module namespace impl3 = "http://example.com/impl3";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare function impl3:f1($a as xs:string) {
                    <impl3>{$a}</impl3>
                };
                """;

        final String query =
                """
                xquery version "1.0";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                <result>
                    {impl1:f1("from main")}\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            try {
                final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                    final Sequence result = executeQuery(broker, compiledXQuery);
                    return Tuple(compiledXQuery.getContext(), result);
                });

                transaction.commit();

                fail("expected XQST0093");

            } catch (final XPathException e) {
                transaction.commit();

                assertEquals(ErrorCodes.XQST0093, e.getErrorCode());
            }
        }
    }

    /**
     * Check that for XQuery 3.1 eXist-db executes the query even when there exists a sequence of library modules MM -> LM1 -> LM2 -> LM3 -> LM1.
     *
     * See issue <a href="https://github.com/eXist-db/exist/pull/4996">#4996</a>.
     * See the XQuery 3.1 spec. section: <a href="https://www.w3.org/TR/xquery-31/#id-module-handling-cycles">4.12.4 Cycles</a>
     */
    @Test
    void xq31CyclicThreeLibraryModules() throws EXistException, IOException, PermissionDeniedException, LockException, SAXException, XPathException {
        final String module1 =
                """
                xquery version "3.1";
                module namespace impl1 = "http://example.com/impl1";
                import module namespace impl2 = "http://example.com/impl2"\
                        at "xmldb:exist:///db/impl2.xqm";
                declare function impl1:f1($a as xs:string) {
                    <impl1>{$a}</impl1>
                };
                """;

        final String module2 =
                """
                xquery version "3.1";
                module namespace impl2 = "http://example.com/impl2";
                import module namespace impl3 = "http://example.com/impl3"\
                        at "xmldb:exist:///db/impl3.xqm";
                declare function impl2:f1($a as xs:string) {
                    <impl2>{$a}</impl2>
                };
                """;

        final String module3 =
                """
                xquery version "3.1";
                module namespace impl3 = "http://example.com/impl3";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                declare function impl3:f1($a as xs:string) {
                    <impl3>{$a}</impl3>
                };
                """;

        final String query =
                """
                xquery version "3.1";
                import module namespace impl1 = "http://example.com/impl1"\
                        at "xmldb:exist:///db/impl1.xqm";
                <result>
                    {impl1:f1("from main")}\
                </result>
                """;

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            // store modules
            storeModules(broker, transaction,"/db",
                    Tuple("impl1.xqm", module1),
                    Tuple("impl2.xqm", module2),
                    Tuple("impl3.xqm", module3)
            );

            // execute query
            final Tuple2<XQueryContext, Sequence> contextAndResult = withCompiledQuery(broker, source, compiledXQuery -> {
                final Sequence result = executeQuery(broker, compiledXQuery);
                return Tuple(compiledXQuery.getContext(), result);
            });

            // check that the result was correct
            assertNotNull(contextAndResult._2);
            assertEquals(1, contextAndResult._2.getItemCount());
            final Element doc = (Element) contextAndResult._2.itemAt(0);
            assertNotNull(doc);

            final javax.xml.transform.Source actual = Input.fromDocument(doc.getOwnerDocument()).build();
            final javax.xml.transform.Source expected = Input.fromString(
                    "<result>" +
                      "<impl1>from main</impl1>" +
                    "</result>"
            ).build();

            final Diff diff = DiffBuilder
                    .compare(expected)
                    .withTest(actual)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

            transaction.commit();
        }
    }

    private void storeModules(final DBBroker broker, final Txn transaction, final String collectionUri, final Tuple2<String, String>... modules) throws PermissionDeniedException, IOException, SAXException, LockException, EXistException {
        // store modules
        try (final Collection collection = broker.openCollection(XmldbURI.create(collectionUri), Lock.LockMode.WRITE_LOCK)) {

            for (final Tuple2<String, String> module : modules) {
                final XmldbURI moduleName = XmldbURI.create(module._1);

                broker.storeDocument(transaction, moduleName, new StringInputSource(module._2.getBytes(UTF_8)), MimeType.XQUERY_TYPE, collection);
            }
        }
    }

    private Sequence executeQuery(final DBBroker broker, final CompiledXQuery compiledXQuery) throws PermissionDeniedException, XPathException {
        final BrokerPool pool = broker.getBrokerPool();
        final XQuery xqueryService = pool.getXQueryService();
        return xqueryService.execute(broker, compiledXQuery, null, new Properties());
    }

    private <T> T withCompiledQuery(final DBBroker broker, final Source source, final Function2E<CompiledXQuery, T, XPathException, PermissionDeniedException> op) throws XPathException, PermissionDeniedException, IOException {
        final BrokerPool pool = broker.getBrokerPool();
        final XQuery xqueryService = pool.getXQueryService();
        final XQueryPool xqueryPool = pool.getXQueryPool();
        final CompiledXQuery compiledQuery = compileQuery(broker, xqueryService, xqueryPool, source);
        try {
            return op.apply(compiledQuery);
        } finally {
            if (compiledQuery != null) {
                xqueryPool.returnCompiledXQuery(source, compiledQuery);
            }
        }
    }

    private CompiledXQuery compileQuery(final DBBroker broker, final XQuery xqueryService, final XQueryPool xqueryPool, final Source query) throws PermissionDeniedException, XPathException, IOException {
        CompiledXQuery compiled = xqueryPool.borrowCompiledXQuery(broker, query);
        XQueryContext context;
        if (compiled == null) {
            context = new XQueryContext(broker.getBrokerPool());
        } else {
            context = compiled.getContext();
            context.prepareForReuse();
        }

        if (compiled == null) {
            compiled = xqueryService.compile(context, query);
        } else {
            compiled.getContext().updateContext(context);
            context.getWatchDog().reset();
        }

        return compiled;
    }
}
