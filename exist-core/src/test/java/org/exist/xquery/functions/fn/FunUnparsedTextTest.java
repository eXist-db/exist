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

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistXmldbEmbeddedServer;
import org.exist.xquery.CompiledXQuery;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.AnyURIValue;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.sun.net.httpserver.HttpServer;
import org.exist.xquery.ErrorCodes;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.extension.RegisterExtension;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
@Execution(ExecutionMode.CONCURRENT)
public class FunUnparsedTextTest {

    @RegisterExtension
    public static final ExistXmldbEmbeddedServer existEmbeddedServer = new ExistXmldbEmbeddedServer(false, true, true);

    @Test
    void unparsedText_dynamicallyAvailableDocument_absoluteUri() throws XPathException, EXistException, PermissionDeniedException {
        final BrokerPool pool = BrokerPool.getInstance();

        final String text = "hello, the time is: " + System.currentTimeMillis();
        final String textUri = "http://from-dynamic-context/doc1";
        final String query = "fn:unparsed-text('" + textUri + "')";

        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            context.addDynamicallyAvailableTextResource(textUri, UTF_8, (broker2, transaction, uri, charset) -> new InputStreamReader(new ByteArrayInputStream(text.getBytes(UTF_8)), charset));

            final XQuery xqueryService = pool.getXQueryService();
            final CompiledXQuery compiled = xqueryService.compile(context, query);
            final Sequence result = xqueryService.execute(broker, compiled, null);

            assertFalse(result.isEmpty());
            assertEquals(1, result.getItemCount());
            assertEquals(Type.STRING, result.itemAt(0).getType());
            assertEquals(text, result.itemAt(0).getStringValue());
        }
    }

    @Test
    void unparsedText_dynamicallyAvailableDocument_relativeUri() throws XPathException, EXistException, PermissionDeniedException, URISyntaxException {
        final BrokerPool pool = BrokerPool.getInstance();

        final String text = "hello, the time is: " + System.currentTimeMillis();
        final String baseUri = "http://from-dynamic-context/";
        final String textRelativeUri = "doc1";
        final String query = "fn:unparsed-text('" + textRelativeUri + "')";

        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            context.setBaseURI(new AnyURIValue(new URI(baseUri)));
            context.addDynamicallyAvailableTextResource(baseUri + textRelativeUri, UTF_8, (broker2, transaction, uri, charset) -> new InputStreamReader(new ByteArrayInputStream(text.getBytes(UTF_8)), charset));

            final XQuery xqueryService = pool.getXQueryService();
            final CompiledXQuery compiled = xqueryService.compile(context, query);
            final Sequence result = xqueryService.execute(broker, compiled, null);

            assertFalse(result.isEmpty());
            assertEquals(1, result.getItemCount());
            assertEquals(Type.STRING, result.itemAt(0).getType());
            assertEquals(text, result.itemAt(0).getStringValue());
        }
    }

    @Test
    void unparsedTextAvailable_dynamicallyAvailableDocument_absoluteUri() throws XPathException, EXistException, PermissionDeniedException {
        final BrokerPool pool = BrokerPool.getInstance();

        final String text = "hello, the time is: " + System.currentTimeMillis();
        final String textUri = "http://from-dynamic-context/doc1";
        final String query = "fn:unparsed-text-available('" + textUri + "')";

        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            context.addDynamicallyAvailableTextResource(textUri, UTF_8, (broker2, transaction, uri, charset) -> new InputStreamReader(new ByteArrayInputStream(text.getBytes(UTF_8)), charset));

            final XQuery xqueryService = pool.getXQueryService();
            final CompiledXQuery compiled = xqueryService.compile(context, query);
            final Sequence result = xqueryService.execute(broker, compiled, null);

            assertFalse(result.isEmpty());
            assertEquals(1, result.getItemCount());
            assertTrue(result.itemAt(0).toJavaObject(Boolean.class).booleanValue());
        }
    }

    @Test
    void unparsedTextAvailable_dynamicallyAvailableDocument_relativeUri() throws XPathException, EXistException, PermissionDeniedException, URISyntaxException {
        final BrokerPool pool = BrokerPool.getInstance();

        final String text = "hello, the time is: " + System.currentTimeMillis();
        final String baseUri = "http://from-dynamic-context/";
        final String textRelativeUri = "doc1";
        final String query = "fn:unparsed-text-available('" + textRelativeUri + "')";

        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            context.setBaseURI(new AnyURIValue(new URI(baseUri)));
            context.addDynamicallyAvailableTextResource(baseUri + textRelativeUri, UTF_8, (broker2, transaction, uri, charset) -> new InputStreamReader(new ByteArrayInputStream(text.getBytes(UTF_8)), charset));

            final XQuery xqueryService = pool.getXQueryService();
            final CompiledXQuery compiled = xqueryService.compile(context, query);
            final Sequence result = xqueryService.execute(broker, compiled, null);

            assertFalse(result.isEmpty());
            assertEquals(1, result.getItemCount());
            assertTrue(result.itemAt(0).toJavaObject(Boolean.class).booleanValue());
        }
    }

    @Test
    void unparsedTextLinesNoDataStream() throws EXistException, PermissionDeniedException {
        final BrokerPool pool = BrokerPool.getInstance();
        final String text = "hello, the time is: " + System.currentTimeMillis();
        final String textUri = "http://from-dynamic-context/doc1";
        final String query = "fn:unparsed-text-lines('" + textUri + "')";
        assertThrows(XPathException.class, () -> {

            try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
                final XQueryContext context = new XQueryContext(pool);
                context.addDynamicallyAvailableTextResource(textUri, UTF_8,
                        (broker2, transaction, uri, charset) -> new InputStreamReader(null, charset));

                final XQuery xqueryService = pool.getXQueryService();
                final CompiledXQuery compiled = xqueryService.compile(context, query);
                final Sequence result = xqueryService.execute(broker, compiled, null);
            }
        });
    }

    @Test
    void emptySequenceEncodingIsATypeError() {
        for (final String function : new String[] {"unparsed-text", "unparsed-text-lines", "unparsed-text-available"}) {
            final XPathException e = assertThrows(XPathException.class, () ->
                    evaluate("fn:" + function + "('http://from-dynamic-context/doc1', ())", null, null, null));
            assertEquals(ErrorCodes.XPTY0004, e.getErrorCode());
        }
    }

    @Test
    void emptyHrefReadsDynamicResourceAtBaseUri() throws Exception {
        final String baseUri = "http://from-dynamic-context/dir/doc1.txt";

        assertEquals("abc", evaluate("fn:unparsed-text('')", baseUri, baseUri, "abc"));
        assertEquals("abc", evaluate("fn:unparsed-text-lines('')", baseUri, baseUri, "abc"));
        assertEquals("true", evaluate("fn:unparsed-text-available('')", baseUri, baseUri, "abc"));
    }

    @Test
    void emptyHrefReadsFileAtBaseUri(@TempDir final Path directory) throws Exception {
        final Path file = Files.writeString(directory.resolve("doc1.txt"), "abc", UTF_8);
        final String baseUri = file.toUri().toString();

        assertEquals("abc", evaluate("fn:unparsed-text('')", baseUri, null, null));
        assertEquals("abc", evaluate("fn:unparsed-text-lines('')", baseUri, null, null));
        assertEquals("true", evaluate("fn:unparsed-text-available('')", baseUri, null, null));
    }

    @Test
    void dynamicResourceIsDecodedWithRequestedEncoding() throws Exception {
        final String uri = "http://from-dynamic-context/doc1";
        final String text = "\u00C3\u00A9";

        assertEquals(text, evaluate("fn:unparsed-text('" + uri + "', 'iso-8859-1')", null, uri, "\u00E9"));
        assertEquals(text, evaluate("fn:unparsed-text-lines('" + uri + "', 'iso-8859-1')", null, uri, "\u00E9"));
        assertEquals("true", evaluate("fn:unparsed-text-available('" + uri + "', 'iso-8859-1')", null, uri, "\u00E9"));
    }

    @Test
    void dynamicResourceWithNonXmlCharacterIsRejected() throws Exception {
        final String uri = "http://from-dynamic-context/doc1";

        for (final String arguments : new String[] {"'" + uri + "'", "'" + uri + "', 'utf-8'"}) {
            for (final String function : new String[] {"unparsed-text", "unparsed-text-lines"}) {
                final XPathException e = assertThrows(XPathException.class, () ->
                        evaluate("fn:" + function + "(" + arguments + ")", null, uri, "a\u0000b"));
                assertEquals(ErrorCodes.FOUT1190, e.getErrorCode());
            }
            assertEquals("false", evaluate("fn:unparsed-text-available(" + arguments + ")", null, uri, "a\u0000b"));
        }
    }

    @Test
    void linesOfFileWithNonXmlCharacterAreRejected(@TempDir final Path directory) throws Exception {
        final Path file = Files.writeString(directory.resolve("doc1.txt"), "a\u0000b", UTF_8);

        final XPathException e = assertThrows(XPathException.class, () ->
                evaluate("fn:unparsed-text-lines('" + file.toUri() + "')", null, null, null));
        assertEquals(ErrorCodes.FOUT1190, e.getErrorCode());
    }

    @Test
    void undecodableFileIsRejected(@TempDir final Path directory) throws Exception {
        final Path file = Files.write(directory.resolve("latin1.txt"), new byte[] {'a', (byte) 0xE9, 'b'});

        assertUndecodable("'" + file.toUri() + "'", ErrorCodes.FOUT1200);
        assertUndecodable("'" + file.toUri() + "', 'utf-8'", ErrorCodes.FOUT1190);
        assertUndecodable("'" + file.toUri() + "', 'us-ascii'", ErrorCodes.FOUT1190);
        assertEquals("a\u00E9b", evaluate("fn:unparsed-text('" + file.toUri() + "', 'iso-8859-1')", null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain; charset=utf-8", "application/octet-stream"})
    void undecodableResponseIsRejected(final String contentType) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final AtomicInteger requests = new AtomicInteger();
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            final byte[] body = {'a', (byte) 0xE9, 'b'};
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(200, body.length);
            try (final OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            final String uri = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/doc1.txt";

            assertUndecodable("'" + uri + "'",
                    contentType.startsWith("text/") ? ErrorCodes.FOUT1190 : ErrorCodes.FOUT1200,
                    () -> assertOneRequest(requests));
            assertUndecodable("'" + uri + "', 'utf-8'", ErrorCodes.FOUT1190, () -> assertOneRequest(requests));
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"error page", "closed connection"})
    void errorCodeDoesNotDependOnASecondRequest(final String laterAnswer) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final AtomicInteger requests = new AtomicInteger();
        server.createContext("/", exchange -> {
            final boolean first = requests.incrementAndGet() == 1;
            if (!first && "closed connection".equals(laterAnswer)) {
                exchange.close();
                return;
            }
            final byte[] body = first ? new byte[] {'a', (byte) 0xE9, 'b'} : "<html/>".getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", first ? "application/octet-stream" : "text/html");
            exchange.sendResponseHeaders(first ? 200 : 500, body.length);
            try (final OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            final String uri = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/doc1.txt";

            assertUndecodable("'" + uri + "'", ErrorCodes.FOUT1200, () -> assertOneRequest(requests));
        } finally {
            server.stop(0);
        }
    }

    private static void assertOneRequest(final AtomicInteger requests) {
        assertEquals(1, requests.getAndSet(0));
    }

    private static void assertUndecodable(final String arguments, final ErrorCodes.ErrorCode expected)
            throws EXistException, PermissionDeniedException, XPathException, URISyntaxException, IOException {
        assertUndecodable(arguments, expected, () -> {
        });
    }

    private static void assertUndecodable(final String arguments, final ErrorCodes.ErrorCode expected,
            final Runnable afterEachCall)
            throws EXistException, PermissionDeniedException, XPathException, URISyntaxException, IOException {
        for (final String function : new String[] {"unparsed-text", "unparsed-text-lines"}) {
            final XPathException e = assertThrows(XPathException.class, () ->
                    evaluate("fn:" + function + "(" + arguments + ")", null, null, null));
            assertEquals(expected, e.getErrorCode());
            afterEachCall.run();
        }
        assertEquals("false", evaluate("fn:unparsed-text-available(" + arguments + ")", null, null, null));
        afterEachCall.run();
    }

    @ParameterizedTest
    @ValueSource(ints = {202, 206, 301})
    void responseOtherThanOkIsNotReadAsText(final int status) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final AtomicInteger requests = new AtomicInteger();
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            final byte[] body = "<html>Moved Permanently</html>".getBytes(UTF_8);
            exchange.getResponseHeaders().add("Location", "https://localhost/moved.txt");
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(status, body.length);
            try (final OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            final String uri = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/doc1.txt";

            for (final String arguments : new String[] {"'" + uri + "'", "'" + uri + "', 'utf-8'"}) {
                for (final String function : new String[] {"unparsed-text", "unparsed-text-lines"}) {
                    final XPathException e = assertThrows(XPathException.class, () ->
                            evaluate("fn:" + function + "(" + arguments + ")", null, null, null));
                    assertEquals(ErrorCodes.FOUT1170, e.getErrorCode());
                    assertOneRequest(requests);
                }
                assertEquals("false", evaluate("fn:unparsed-text-available(" + arguments + ")", null, null, null));
                assertOneRequest(requests);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void responseOkIsReadAsText() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final AtomicInteger requests = new AtomicInteger();
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            final byte[] body = "hello".getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (final OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            final String uri = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/doc1.txt";

            for (final String arguments : new String[] {"'" + uri + "'", "'" + uri + "', 'utf-8'"}) {
                for (final String function : new String[] {"unparsed-text", "unparsed-text-lines"}) {
                    assertEquals("hello", evaluate("fn:" + function + "(" + arguments + ")", null, null, null));
                    assertOneRequest(requests);
                }
                assertEquals("true", evaluate("fn:unparsed-text-available(" + arguments + ")", null, null, null));
                assertOneRequest(requests);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void jsonDocDecodesDynamicResourceWithRegisteredEncoding() throws Exception {
        final String uri = "http://from-dynamic-context/doc1.json";
        final String text = "\u00E9";

        assertEquals(text, evaluate("fn:json-doc('" + uri + "')", null, uri, "\"" + text + "\"", ISO_8859_1));
    }

    private static String evaluate(final String query, final String baseUri, final String resourceUri, final String resource)
            throws EXistException, PermissionDeniedException, XPathException, URISyntaxException, IOException {
        return evaluate(query, baseUri, resourceUri, resource, UTF_8);
    }

    private static String evaluate(final String query, final String baseUri, final String resourceUri, final String resource,
            final Charset encoding)
            throws EXistException, PermissionDeniedException, XPathException, URISyntaxException, IOException {
        final BrokerPool pool = BrokerPool.getInstance();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            if (baseUri != null) {
                context.setBaseURI(new AnyURIValue(new URI(baseUri)));
            }
            if (resourceUri != null) {
                context.addDynamicallyAvailableTextResource(resourceUri, encoding, (broker2, transaction, uri, charset) ->
                        new InputStreamReader(new ByteArrayInputStream(resource.getBytes(encoding)), charset));
            }

            final XQuery xqueryService = pool.getXQueryService();
            final CompiledXQuery compiled = xqueryService.compile(context, query);
            return xqueryService.execute(broker, compiled, null).getStringValue();
        }
    }
}
