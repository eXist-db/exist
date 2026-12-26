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

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.easymock.EasyMock.anyString;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code XQueryURLRewrite#findSourceFromFs(String, String[])} passed
 * {@code ServletContext#getRealPath(String)}'s result straight into {@code Path.of()} without a null
 * check. The Servlet API explicitly permits {@code getRealPath()} to return {@code null} when the
 * container cannot map a path to disk (e.g. a webapp not exploded on disk), which -- since this
 * method sits on the controller.xql lookup path exercised by every filesystem-routed request through
 * {@code XQueryURLRewrite} -- would throw an unhandled {@link NullPointerException} on effectively
 * every request. Same defect shape as eXist-db/exist#6615.
 */
class XQueryURLRewriteFindSourceFromFsTest {

    @Test
    void nullRealPathReturnsNullInsteadOfNPE() {
        final XQueryURLRewrite rewrite = createRewrite(null);

        // Before the fix: Path.of(null) throws NullPointerException.
        final Object sourceInfo = rewrite.findSourceFromFs("/", new String[]{"apps", "optimize.xql"});
        assertNull(sourceInfo, "no filesystem controller can be found when the container has no real path");
    }

    /**
     * A root controller with the legacy name is found for every path that has no controller of its own.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "resources", "robots.txt", "nothing-here.x", "nothing/here"})
    void legacyRootControllerIsFound(final String path, @TempDir final Path baseDir) throws IOException {
        Files.createFile(baseDir.resolve(XQueryURLRewrite.LEGACY_XQUERY_CONTROLLER_FILENAME));
        Files.createFile(baseDir.resolve("robots.txt"));
        Files.createDirectory(baseDir.resolve("resources"));

        final Object sourceInfo = createRewrite(baseDir.toString()).findSourceFromFs("/", path.split("/"));
        assertNotNull(sourceInfo, "the root controller.xql should be found for /" + path);
    }

    private static XQueryURLRewrite createRewrite(final String realPath) {
        final ServletContext mockContext = createNiceMock(ServletContext.class);
        expect(mockContext.getRealPath(anyString())).andReturn(realPath).anyTimes();
        replay(mockContext);

        final ServletConfig mockConfig = createNiceMock(ServletConfig.class);
        expect(mockConfig.getServletContext()).andReturn(mockContext).anyTimes();
        replay(mockConfig);

        final XQueryURLRewrite rewrite = new XQueryURLRewrite();
        rewrite.init(mockConfig);
        return rewrite;
    }
}
