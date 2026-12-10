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
package org.exist.source;

import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SourceFactory#getSource} and {@link UrlConnections#open} ask {@link ExternalAccess}
 * themselves, so that a caller which forgets to cannot read a file or fetch a URL for a user who
 * may not. Only the variants which say "trusted" in their name do not ask.
 */
class SourceFactoryExternalAccessTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";
    /** nothing listens on that port: a refused connection would say so, not "not allowed" */
    private static final String URL = "http://127.0.0.1:1/x.xq";

    @TempDir
    static Path directory;

    private static Path file;

    @BeforeAll
    static void writeFile() throws IOException {
        file = directory.resolve("secret.xq");
        Files.writeString(file, "'" + SECRET + "'", StandardCharsets.UTF_8);
    }

    @AfterEach
    void resetNetworkAccessGroup() {
        // as the test conf.xml, generated from the distribution's, says
        existEmbeddedServer.getBrokerPool().getConfiguration().setProperty(ExternalAccess.PROPERTY_NETWORK_ACCESS_GROUP,
                new ExternalAccess.NetworkAccessGroup(ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP));
    }

    @FunctionalInterface
    private interface WithBroker<T> {
        T apply(DBBroker broker) throws Exception;
    }

    private static <T> T as(final Subject subject, final WithBroker<T> action) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return action.apply(broker);
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static String read(final Source source) throws IOException {
        try (final InputStream is = source.getInputStream()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void dbaReadsFile() throws Exception {
        assertThat(SourceFactoryExternalAccessTest.<String>as(dba(), broker -> read(SourceFactory.getSource(broker, null, file.toUri().toString(), false)))).contains(SECRET);
        assertThat(SourceFactoryExternalAccessTest.<String>as(dba(), broker -> read(SourceFactory.getSource(broker, null, file.toString(), false)))).contains(SECRET);
        assertThat(SourceFactoryExternalAccessTest.<String>as(dba(), broker -> read(SourceFactory.getSource(broker, directory.toString(), "secret.xq", false)))).contains(SECRET);
    }

    @Test
    void guestIsRefusedFileUri() {
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, file.toUri().toString(), false)))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("not allowed to read from the file system");
    }

    @Test
    void guestIsRefusedFileUriWhetherTheFileExistsOrNot() {
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, directory.resolve("missing.xq").toUri().toString(), false)))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("not allowed to read from the file system");
    }

    @Test
    void guestIsRefusedFileUrlWhichIsNotSpelledLikeOne() {
        final String fileUri = file.toUri().toString();
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, "FILE" + fileUri.substring("file".length()), false)))
                .isInstanceOf(PermissionDeniedException.class);
    }

    @Test
    void pathWithoutSchemeIsNotTheFileSystemForGuest() throws Exception {
        // the same answer for a file which exists and for one which does not
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, file.toString(), false))).isNull();
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, directory.resolve("missing.xq").toString(), false))).isNull();
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, directory.toString(), "secret.xq", false))).isNull();
    }

    @Test
    void guestIsRefusedRemoteUrlBeforeAnythingConnects() {
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, URL, false)))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("not allowed to read from a remote URL");
    }

    @Test
    void memberOfTheNamedGroupGetsRemoteUrl() throws Exception {
        // conf.xml cannot name the guest group (parse refuses it); constructed here to have a group the guest subject is in
        existEmbeddedServer.getBrokerPool().getConfiguration().setProperty(ExternalAccess.PROPERTY_NETWORK_ACCESS_GROUP,
                new ExternalAccess.NetworkAccessGroup(org.exist.security.SecurityManager.GUEST_GROUP));
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, URL, false))).isInstanceOf(URLSource.class);
    }

    @Test
    void withoutBrokerNothingOutsideTheDatabaseIsRead() throws Exception {
        assertThatThrownBy(() -> SourceFactory.getSource(null, null, file.toUri().toString(), false))
                .isInstanceOf(PermissionDeniedException.class);
        assertThat(SourceFactory.getSource(null, null, file.toString(), false)).isNull();
        assertThatThrownBy(() -> SourceFactory.getSource(null, null, URL, false))
                .isInstanceOf(PermissionDeniedException.class);
    }

    @Test
    void trustedSourceIsReadForGuest() throws Exception {
        assertThat(SourceFactoryExternalAccessTest.<String>as(guest(), broker -> read(SourceFactory.getTrustedSource(broker, null, file.toUri().toString(), false)))).contains(SECRET);
        assertThat(SourceFactoryExternalAccessTest.<String>as(guest(), broker -> read(SourceFactory.getTrustedSource(broker, directory.toString(), "secret.xq", false)))).contains(SECRET);
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getTrustedSource(broker, null, URL, false))).isInstanceOf(URLSource.class);
    }

    @Test
    void classPathIsReadForGuest() throws Exception {
        assertThat(SourceFactoryExternalAccessTest.<Source>as(guest(), broker -> SourceFactory.getSource(broker, null, "resource:org/exist/xquery/external-classpath-library-module.xqm", false))).isNotNull();
    }

    @Test
    void urlConnectionsRefusesGuest() {
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Object>as(guest(), broker -> UrlConnections.open(broker, new URL(URL))))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("not allowed to read from a remote URL");
        assertThatThrownBy(() -> SourceFactoryExternalAccessTest.<Object>as(guest(), broker -> UrlConnections.openStream(broker, file.toUri().toURL())))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("not allowed to read from the file system");
    }

    @Test
    void urlConnectionsOpensForDba() throws Exception {
        assertThat(SourceFactoryExternalAccessTest.<String>as(dba(), broker -> {
            try (final InputStream is = UrlConnections.openStream(broker, file.toUri().toURL())) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        })).contains(SECRET);
    }
}
