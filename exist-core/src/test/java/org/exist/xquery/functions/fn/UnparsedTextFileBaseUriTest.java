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

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.ErrorCodes;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.Sequence;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.ClassRule;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A relative reference which the static base URI of the query turns into a file on the server is
 * read from the file system, so it is for a dba only. A Java test, because the base URI has to be
 * declared in the prolog of the main module.
 */
public class UnparsedTextFileBaseUriTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";

    @ClassRule
    public static final TemporaryFolder TEMPORARY_FOLDER = new TemporaryFolder();

    private static Path directory;

    private static String prolog;

    @BeforeClass
    public static void writeFile() throws IOException {
        directory = TEMPORARY_FOLDER.getRoot().toPath();
        Files.write(directory.resolve("secret.txt"), SECRET.getBytes(StandardCharsets.UTF_8));
        prolog = "declare base-uri '" + directory.toUri() + "';\n";
    }

    private static Sequence query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            final Sequence result = pool.getXQueryService().execute(broker, prolog + query, null);
            // materialize while the broker is held
            result.getItemCount();
            return result;
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    @Test
    public void dbaReadsRelativeToFileBaseUri() throws Exception {
        assertThat(query(dba(), "unparsed-text('secret.txt')").getStringValue()).isEqualTo(SECRET);
        assertThat(query(dba(), "unparsed-text-lines('secret.txt')").getStringValue()).isEqualTo(SECRET);
        assertThat(query(dba(), "unparsed-text-available('secret.txt')").effectiveBooleanValue()).isTrue();
    }

    @Test
    public void guestDoesNotReadRelativeToFileBaseUri() throws Exception {
        assertThatThrownBy(() -> query(guest(), "unparsed-text('secret.txt')"))
                .isInstanceOfSatisfying(XPathException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCodes.FOUT1170))
                .hasMessageNotContaining(SECRET);
        assertThatThrownBy(() -> query(guest(), "unparsed-text-lines('secret.txt')"))
                .isInstanceOfSatisfying(XPathException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCodes.FOUT1170));
        assertThat(query(guest(), "unparsed-text-available('secret.txt')").effectiveBooleanValue()).isFalse();
    }

    @Test
    public void guestDoesNotReadAbsolutePathWithFileBaseUri() {
        final String path = directory.resolve("secret.txt").toUri().getRawPath();
        assertThatThrownBy(() -> query(guest(), "unparsed-text('" + path + "')"))
                .isInstanceOfSatisfying(XPathException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCodes.FOUT1170));
    }
}
