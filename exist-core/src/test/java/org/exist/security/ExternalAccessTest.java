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

import org.exist.security.ExternalAccess.Location;
import org.exist.security.ExternalAccess.Mode;
import org.exist.security.ExternalAccess.UrlAccess;
import org.exist.security.internal.RealmImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.mock;
import static org.easymock.EasyMock.replay;

class ExternalAccessTest {

    private static final int SOME_USER_ID = RealmImpl.GUEST_ACCOUNT_ID + 100;

    private static Subject subject(final String name, final int id, final boolean dba, final boolean authenticated) {
        final Subject subject = mock(Subject.class);
        expect(subject.getName()).andReturn(name).anyTimes();
        expect(subject.getId()).andReturn(id).anyTimes();
        expect(subject.hasDbaRole()).andReturn(dba).anyTimes();
        expect(subject.isAuthenticated()).andReturn(authenticated).anyTimes();
        replay(subject);
        return subject;
    }

    private static Subject dba() {
        return subject("admin", RealmImpl.ADMIN_ACCOUNT_ID, true, true);
    }

    private static Subject user() {
        return subject("user", SOME_USER_ID, false, true);
    }

    private static Subject guest() {
        // the REST server and XML-RPC log guest in, so guest counts as authenticated to Subject
        return subject("guest", RealmImpl.GUEST_ACCOUNT_ID, false, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "file:///etc/passwd",
            "file:/etc/passwd",
            "FILE:///etc/passwd",
            "File:/etc/passwd",
            "file://server/share/secret.txt",
            "C:/Windows/win.ini",
            "C:\\Windows\\win.ini",
            "c:\\",
            "c:/",
            "c:win.ini",
            "C:..\\win.ini",
            "not a uri at all",
            " file:///etc/passwd",
            "jar:file:/opt/exist/lib/exist-core.jar!/conf.xml",
            "JAR:FILE:/opt/exist/lib/exist-core.jar!/conf.xml",
            "jar:file:/opt/exist/lib/exist-core.jar"
    })
    void fileSystem(final String location) {
        assertThat(ExternalAccess.classify(location)).isEqualTo(Location.FILE_SYSTEM);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/db",
            "/db/",
            "/db/apps/myapp/data/config.xml",
            "/db/apps/../system/x.xml",
            "/db/apps/a%20b.xml",
            "/db/../etc/passwd",
            "/db/apps/../../etc/passwd",
            "/db/%2e%2e/etc/passwd",
            "/etc/passwd",
            "../../etc/passwd",
            "config.xml",
            "db/apps/x.xml",
            "xmldb:exist:///db/apps/x.xml",
            "xmldb:exist:/db/apps/x.xml",
            "xmldb:///db/apps/x.xml",
            "XMLDB:exist:///db/apps/x.xml",
            "xmldb:exist://embedded-eXist-server/db/apps/x.xml"
    })
    void database(final String location) {
        assertThat(ExternalAccess.classify(location)).isEqualTo(Location.DATABASE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "resource:org/exist/xquery/lib/test.xq",
            "RESOURCE:org/exist/xquery/lib/test.xq"
    })
    void classpath(final String location) {
        assertThat(ExternalAccess.classify(location)).isEqualTo(Location.CLASSPATH);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://example.com/sheet.xsl",
            "HTTPS://example.com/sheet.xsl",
            "ftp://example.com/x",
            "xmldb:exist://example.com:8080/exist/xmlrpc/db/x.xml",
            "xmldb:exist://localhost:8080/exist/xmlrpc/db/x.xml",
            "jar:http://example.com/a.jar!/x.xml",
            "jar:xmldb:exist:///db/a.jar!/x.xml",
            "jar:resource:a.jar!/x.xml",
            "jar:a.jar!/x.xml",
            "data:text/plain,hello",
            "netdoc:/etc/passwd",
            "unknown:whatever"
    })
    void remote(final String location) {
        assertThat(ExternalAccess.classify(location)).isEqualTo(Location.REMOTE);
    }

    @ParameterizedTest
    @EnumSource(UrlAccess.class)
    void databaseIsLeftToResourcePermissions(final UrlAccess urlAccess) {
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.DATABASE, mode)).isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(UrlAccess.class)
    void classpathIsReadOnly(final UrlAccess urlAccess) {
        assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.CLASSPATH, Mode.READ)).isTrue();
        assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.CLASSPATH, Mode.WRITE)).isFalse();
        assertThat(ExternalAccess.isAllowed(dba(), urlAccess, Location.CLASSPATH, Mode.WRITE)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(UrlAccess.class)
    void fileSystemIsDbaOnlyWhateverUrlAccessIs(final UrlAccess urlAccess) {
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(dba(), urlAccess, Location.FILE_SYSTEM, mode)).isTrue();
            assertThat(ExternalAccess.isAllowed(user(), urlAccess, Location.FILE_SYSTEM, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.FILE_SYSTEM, mode)).isFalse();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "DBA,           true, false, false",
            "AUTHENTICATED, true, true,  false",
            "ALL,           true, true,  true"
    })
    void remoteReadFollowsUrlAccess(final UrlAccess urlAccess, final boolean dba, final boolean user, final boolean guest) {
        assertThat(ExternalAccess.isAllowed(dba(), urlAccess, Location.REMOTE, Mode.READ)).isEqualTo(dba);
        assertThat(ExternalAccess.isAllowed(user(), urlAccess, Location.REMOTE, Mode.READ)).isEqualTo(user);
        assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.REMOTE, Mode.READ)).isEqualTo(guest);
    }

    @Test
    void unauthenticatedUserIsNotAuthenticated() {
        final Subject unauthenticated = subject("user", SOME_USER_ID, false, false);
        assertThat(ExternalAccess.isAllowed(unauthenticated, UrlAccess.AUTHENTICATED, Location.REMOTE, Mode.READ)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(UrlAccess.class)
    void remoteWriteIsDbaOnlyWhateverUrlAccessIs(final UrlAccess urlAccess) {
        assertThat(ExternalAccess.isAllowed(dba(), urlAccess, Location.REMOTE, Mode.WRITE)).isTrue();
        assertThat(ExternalAccess.isAllowed(user(), urlAccess, Location.REMOTE, Mode.WRITE)).isFalse();
        assertThat(ExternalAccess.isAllowed(guest(), urlAccess, Location.REMOTE, Mode.WRITE)).isFalse();
    }

    @Test
    void checkDeniesWithoutEchoingTheTarget() {
        assertThatThrownBy(() -> ExternalAccess.check(guest(), UrlAccess.ALL, URI.create("FILE:///etc/passwd"), Mode.READ))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'guest' is not allowed to read from the file system");
        assertThatThrownBy(() -> ExternalAccess.check(user(), UrlAccess.ALL, URI.create("file:///opt/exist/lib/evil.jar"), Mode.WRITE))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'user' is not allowed to write to the file system");
        assertThatThrownBy(() -> ExternalAccess.check(guest(), UrlAccess.DBA, URI.create("http://example.com/sheet.xsl"), Mode.READ))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'guest' is not allowed to read from a remote URL");
        assertThatThrownBy(() -> ExternalAccess.check(dba(), UrlAccess.ALL, URI.create("resource:org/exist/x.xq"), Mode.WRITE))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'admin' is not allowed to write to the class path");
    }

    @Test
    void checkAllows() {
        assertThatCode(() -> ExternalAccess.check(dba(), UrlAccess.DBA, Paths.get("/etc/passwd").toUri(), Mode.READ)).doesNotThrowAnyException();
        assertThatCode(() -> ExternalAccess.check(guest(), UrlAccess.DBA, URI.create("xmldb:exist:///db/x.xml"), Mode.WRITE)).doesNotThrowAnyException();
        assertThatCode(() -> ExternalAccess.check(guest(), UrlAccess.ALL, URI.create("http://example.com/x.xml"), Mode.READ)).doesNotThrowAnyException();
    }

    @Test
    void parseUrlAccess() {
        assertThat(UrlAccess.parse("dba")).isEqualTo(UrlAccess.DBA);
        assertThat(UrlAccess.parse("authenticated")).isEqualTo(UrlAccess.AUTHENTICATED);
        assertThat(UrlAccess.parse(" ALL ")).isEqualTo(UrlAccess.ALL);
        assertThat(UrlAccess.parse("everyone")).isNull();
        assertThat(UrlAccess.parse(null)).isNull();
        assertThat(UrlAccess.from(null)).isEqualTo(UrlAccess.DBA);
    }
}
