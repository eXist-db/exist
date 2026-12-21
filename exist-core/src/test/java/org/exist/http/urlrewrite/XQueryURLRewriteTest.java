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

import java.util.HashMap;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Cache;
import com.googlecode.junittoolbox.ParallelRunner;
import org.easymock.EasyMock;
import javax.servlet.http.HttpServletRequest;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.exist.http.urlrewrite.XQueryURLRewrite.RequestWrapper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.easymock.EasyMock.verify;

/**
 *
 * @author aretter
 */
@RunWith(ParallelRunner.class)
public class XQueryURLRewriteTest
{
    @Test
    public void adjustPathForSourceLookup_fullXmldbUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "xmldb:exist:///db/adamretter.org.uk/";
        String path = "/db/adamretter.org.uk/blog/entries/some-entry.xml?edit";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals(adjustedPath, "blog/entries/some-entry.xml?edit");
    }

    @Test
    public void adjustPathForSourceLookup_dbUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "/";
        String path = "/db/adamretter.org.uk/blog/entries/some-entry.xml?edit";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals(adjustedPath, "adamretter.org.uk/blog/entries/some-entry.xml?edit");
    }

    @Test
    public void adjustPathForSourceLookup_fsUri() {
        XQueryURLRewrite rewriter = new XQueryURLRewrite();


        String basePath = "/";
        String path = "/xquery/functions.xql";

        String adjustedPath = rewriter.adjustPathForSourceLookup(basePath, path);

        assertEquals(adjustedPath, "xquery/functions.xql");
    }

    @Test
    public void requestWrapper_copiesRequestParams() {

        final Map<String, String[]> testParameterMap = new HashMap<String, String[]>();
        testParameterMap.put("paramName1", new String[] {"value1", "value1.1"});
        testParameterMap.put("paramName2", new String[] {"value2", "value2.1"});

        HttpServletRequest mockHttpServletRequest = EasyMock.createMock(HttpServletRequest.class);

        //standard request wrapper stuff
        expect(mockHttpServletRequest.getContentType()).andReturn("text/xml");
        //end standard request wrapper stuff

        expect(mockHttpServletRequest.getParameterMap()).andReturn(testParameterMap);


        replay(mockHttpServletRequest);
        RequestWrapper wrapper = new RequestWrapper(mockHttpServletRequest);
        verify(mockHttpServletRequest);

        assertEquals(testParameterMap.size(), wrapper.getParameterMap().size());

        for(String paramName : testParameterMap.keySet()) {
            assertArrayEquals(testParameterMap.get(paramName), wrapper.getParameterMap().get(paramName));
        }
    }

    @Test
    public void requestWrapper_addsParamAftercopiesRequestParams() {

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
        RequestWrapper wrapper = new RequestWrapper(mockHttpServletRequest);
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

    private static ControllerForward root(final String serverName) throws ParserConfigurationException {
        final Element config = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument().createElement("root");
        config.setAttribute("pattern", "/apps");
        config.setAttribute("path", "xmldb:exist:///db/apps");
        final ControllerForward root = new ControllerForward(config, "/apps/test/index.html");
        root.setServerName(serverName);
        return root;
    }

    @Test
    public void urlCacheKey_isMethodPathAndQueryString() throws ParserConfigurationException {
        assertEquals("GET /apps/test/index.html", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", null));
        assertEquals("GET /apps/test/index.html", XQueryURLRewrite.urlCacheKey(root(null), "GET", "/apps/test/index.html", null));
        assertEquals("HEAD /apps/test/index.html", XQueryURLRewrite.urlCacheKey(null, "HEAD", "/apps/test/index.html", null));
        assertEquals("GET /apps/test/index.html?a=1&b=2", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", "a=1&b=2"));
        assertEquals("GET /apps/test/index.html?", XQueryURLRewrite.urlCacheKey(null, "GET", "/apps/test/index.html", ""));
    }

    @Test
    public void urlCacheKey_hasTheServerNameOfTheRoot() throws ParserConfigurationException {
        // the name which controller-config.xml binds the root to, not the Host header of the request
        final ControllerForward root = root("Example1.COM");
        assertEquals("GET example1.com/apps/test/index.html", XQueryURLRewrite.urlCacheKey(root, "GET", "/apps/test/index.html", null));
        assertEquals("GET example1.com/apps/test/index.html?a=1", XQueryURLRewrite.urlCacheKey(root.copy(), "GET", "/apps/test/index.html", "a=1"));
    }

    @Test
    public void urlCache_isUsedForRequestsWhichReadOnly() {
        assertTrue(XQueryURLRewrite.usesUrlCache("GET"));
        assertTrue(XQueryURLRewrite.usesUrlCache("HEAD"));
        for (final String method : new String[] { "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "PROPFIND" }) {
            assertFalse(method, XQueryURLRewrite.usesUrlCache(method));
        }
    }

    @Test
    public void urlCache_isBoundedForManyUrls() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        final long fits = XQueryURLRewrite.URL_CACHE_MAX_WEIGHT / XQueryURLRewrite.URL_CACHE_ENTRY_WEIGHT;

        for (long i = 0; i < 2 * fits; i++) {
            cache.put("/apps/test/" + i, value);
        }
        cache.cleanUp();

        assertTrue("entries: " + cache.estimatedSize(), cache.estimatedSize() <= fits);
        assertTrue("entries: " + cache.estimatedSize(), cache.estimatedSize() > 0);
    }

    @Test
    public void urlCache_isBoundedForLongUrls() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        final StringBuilder longPath = new StringBuilder("/apps/test/");
        while (longPath.length() < 8000) {
            longPath.append('a');
        }
        final long fits = XQueryURLRewrite.URL_CACHE_MAX_WEIGHT / longPath.length();

        for (long i = 0; i < 2 * fits; i++) {
            cache.put(longPath.toString() + i, value);
        }
        cache.cleanUp();

        long cached = 0;
        for (final String key : cache.asMap().keySet()) {
            cached += key.length();
        }
        assertTrue("characters: " + cached, cached <= XQueryURLRewrite.URL_CACHE_MAX_WEIGHT);
    }

    @Test
    public void urlCache_returnsWhatWasPut() {
        final Cache<String, Object> cache = XQueryURLRewrite.newUrlCache();
        final Object value = new Object();
        cache.put("/apps/test/index.html", value);

        assertNotNull(cache.getIfPresent("/apps/test/index.html"));
        cache.invalidateAll();
        assertEquals(0, cache.asMap().size());
    }
}
