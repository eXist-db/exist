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
package org.exist.http.urlrewrite;

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import java.util.HashMap;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Cache;
import org.easymock.EasyMock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import jakarta.servlet.http.HttpServletRequest;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.easymock.EasyMock.verify;

/**
 *
 * @author aretter
 */
@Execution(ExecutionMode.CONCURRENT)
class XQueryURLRewriteTest
{
    @Test
    void adjustPathForSourceLookup_fullXmldbUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "xmldb:exist:///db/adamretter.org.uk/";
        String path = "/db/adamretter.org.uk/blog/entries/some-entry.xml?edit";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals("blog/entries/some-entry.xml?edit", adjustedPath);
    }

    @Test
    void adjustPathForSourceLookup_dbUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "/";
        String path = "/db/adamretter.org.uk/blog/entries/some-entry.xml?edit";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals("adamretter.org.uk/blog/entries/some-entry.xml?edit", adjustedPath);
    }

    @Test
    void adjustPathForSourceLookup_fsUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "/";
        String path = "/xquery/functions.xql";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals("xquery/functions.xql", adjustedPath);
    }

    @Test
    void requestWrapper_copiesRequestParams() {

        final Map<String, String[]> testParameterMap = new HashMap<String, String[]>();
        testParameterMap.put("paramName1", new String[] {"value1", "value1.1"});
        testParameterMap.put("paramName2", new String[] {"value2", "value2.1"});

        HttpServletRequest mockHttpServletRequest = EasyMock.createMock(HttpServletRequest.class);

        //standard request wrapper stuff
        expect(mockHttpServletRequest.getContentType()).andReturn("text/xml");
        //end standard request wrapper stuff

        expect(mockHttpServletRequest.getParameterMap()).andReturn(testParameterMap);


        replay(mockHttpServletRequest);
        ControllerRequestWrapper wrapper = new ControllerRequestWrapper(mockHttpServletRequest);
        verify(mockHttpServletRequest);

        assertEquals(testParameterMap.size(), wrapper.getParameterMap().size());

        for(String paramName : testParameterMap.keySet()) {
            assertArrayEquals(testParameterMap.get(paramName), wrapper.getParameterMap().get(paramName));
        }
    }

    @Test
    void requestWrapper_addsParamAftercopiesRequestParams() {

        final Map<String, String[]> testParameterMap = new HashMap<String, String[]>();
        testParameterMap.put("paramName1", new String[] {"value1", "value1.1"});
        testParameterMap.put("paramName2", new String[] {"value2", "value2.1"});

        final String newRequestParamName = "newParamName";
        final String newRequestParamValue = "newParamValue";

        HttpServletRequest mockHttpServletRequest = EasyMock.createMock(HttpServletRequest.class);

        //standard request wrapper stuff
        expect(mockHttpServletRequest.getContentType()).andReturn("text/xml");
        //end standard request wrapper stuff

        expect(mockHttpServletRequest.getParameterMap()).andReturn(testParameterMap);


        replay(mockHttpServletRequest);
        ControllerRequestWrapper wrapper = new ControllerRequestWrapper(mockHttpServletRequest);
        wrapper.addParameter(newRequestParamName, newRequestParamValue);
        verify(mockHttpServletRequest);

        final Map<String, String[]> newTestParameterMap = new HashMap<String, String[]>();
        newTestParameterMap.putAll(testParameterMap);
        newTestParameterMap.put(newRequestParamName, new String[] {newRequestParamValue });

        assertEquals(newTestParameterMap.size(), wrapper.getParameterMap().size());

        for(String paramName : newTestParameterMap.keySet()) {
            assertArrayEquals(newTestParameterMap.get(paramName), wrapper.getParameterMap().get(paramName));
        }
    }

    @Test
    void getServletPathSafelyReturnsServletPath() {
        HttpServletRequest mockHttpServletRequest = EasyMock.createMock(HttpServletRequest.class);

        // XQueryURLRewrite is always mapped with url-pattern "/*" (see web.xml), a
        // path-prefix mapping with an empty prefix, so getServletPath() is "" in practice.
        expect(mockHttpServletRequest.getServletPath()).andReturn("");

        replay(mockHttpServletRequest);
        String servletPath = XQueryURLRewrite.getServletPathSafely(mockHttpServletRequest);
        verify(mockHttpServletRequest);

        assertEquals("", servletPath);
    }

    /**
     * Under Jetty 12's EE10 servlet module, {@code getServletPath()} throws
     * {@link IllegalArgumentException} for a request whose URI carries a
     * recorded ambiguity violation (e.g. a real '/' next to an encoded
     * '%2F'). This must not propagate and fail the whole request. Since
     * XQueryURLRewrite is always mapped with url-pattern "/*", the answer
     * Jetty refuses to give is always "" anyway (see getServletPathSafely's
     * javadoc) -- see https://github.com/eXist-db/exist/issues/6618.
     */
    @Test
    void getServletPathSafelyToleratesAmbiguousUriException() {
        HttpServletRequest mockHttpServletRequest = EasyMock.createMock(HttpServletRequest.class);

        expect(mockHttpServletRequest.getServletPath())
                .andThrow(new IllegalArgumentException("400: Ambiguous URI encoding"));
        expect(mockHttpServletRequest.getRequestURI()).andReturn("/exist/apps/foo/bar%2Fbaz");

        replay(mockHttpServletRequest);
        String servletPath = XQueryURLRewrite.getServletPathSafely(mockHttpServletRequest);
        verify(mockHttpServletRequest);

        assertEquals("", servletPath);
    }

    private static ControllerForward root(final String serverName) throws ParserConfigurationException {
        final Element config = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument().createElement("root");
        config.setAttribute("pattern", "/apps");
        config.setAttribute("path", "xmldb:exist:///db/apps");
        final ControllerForward root = new ControllerForward(config, "/apps/test/index.html");
        root.setServerName(serverName);
        return root;
    }

    @Test
    void urlCacheKey_isMethodPathAndQueryString() throws ParserConfigurationException {
        assertEquals("GET /apps/test/index.html", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", null));
        assertEquals("GET /apps/test/index.html", XQueryURLRewrite.urlCacheKey(root(null), "GET", "/apps/test/index.html", null));
        assertEquals("HEAD /apps/test/index.html", XQueryURLRewrite.urlCacheKey(null, "HEAD", "/apps/test/index.html", null));
        assertEquals("GET /apps/test/index.html?a=1&b=2", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", "a=1&b=2"));
        assertEquals("GET /apps/test/index.html?", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", ""));
    }

    @Test
    void urlCacheKey_hasTheServerNameOfTheRoot() throws ParserConfigurationException {
        // the name which controller-config.xml binds the root to, not the Host header of the request
        final ControllerForward root = root("Example1.COM");
        assertEquals("GET example1.com/apps/test/index.html", XQueryURLRewrite.urlCacheKey(root, "GET", "/apps/test/index.html", null));
        assertEquals("GET example1.com/apps/test/index.html?a=1", XQueryURLRewrite.urlCacheKey(root.copy(), "GET", "/apps/test/index.html", "a=1"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "GET", "HEAD" })
    void urlCache_isUsedForRequestsWhichRead(final String method) {
        assertTrue(XQueryURLRewrite.usesUrlCache(method));
    }

    @ParameterizedTest
    @ValueSource(strings = { "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "PROPFIND" })
    void urlCache_isNotUsedForOtherRequests(final String method) {
        assertFalse(XQueryURLRewrite.usesUrlCache(method));
    }

    @Test
    void urlCache_isBoundedForManyUrls() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        final long fits = XQueryURLRewrite.URL_CACHE_MAX_WEIGHT / XQueryURLRewrite.URL_CACHE_ENTRY_WEIGHT;

        for (long i = 0; i < 2 * fits; i++) {
            cache.put("/apps/test/" + i, value);
        }
        cache.cleanUp();

        assertTrue(cache.estimatedSize() <= fits, "entries: " + cache.estimatedSize());
        assertTrue(cache.estimatedSize() > 0, "entries: " + cache.estimatedSize());
    }

    @Test
    void urlCache_isBoundedForLongUrls() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        final String longPath = "/apps/test/" + "a".repeat(8000);
        final long fits = XQueryURLRewrite.URL_CACHE_MAX_WEIGHT / longPath.length();

        for (long i = 0; i < 2 * fits; i++) {
            cache.put(longPath + i, value);
        }
        cache.cleanUp();

        final long cached = cache.asMap().keySet().stream().mapToLong(String::length).sum();
        assertTrue(cached <= XQueryURLRewrite.URL_CACHE_MAX_WEIGHT, "characters: " + cached);
    }

    @Test
    void urlCache_returnsWhatWasPut() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        cache.put("/apps/test/index.html", value);

        assertNotNull(cache.getIfPresent("/apps/test/index.html"));
        cache.invalidateAll();
        assertEquals(0, cache.asMap().size());
    }
}
