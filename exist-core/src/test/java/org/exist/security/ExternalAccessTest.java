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

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.exist.security.ExternalAccess.Location;
import org.exist.security.ExternalAccess.Mode;
import org.exist.security.ExternalAccess.NetworkAccessGroup;
import org.exist.security.internal.RealmImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.easymock.EasyMock.anyString;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.getCurrentArgument;
import static org.easymock.EasyMock.mock;
import static org.easymock.EasyMock.replay;

class ExternalAccessTest {

    private static final int SOME_USER_ID = RealmImpl.GUEST_ACCOUNT_ID + 100;

    private static final String NETWORK = NetworkAccessGroup.DEFAULT_GROUP;

    private static Subject subject(final String name, final int id, final boolean dba, final String... groups) {
        final Set<String> memberOf = new HashSet<>(Arrays.asList(groups));
        final Subject subject = mock(Subject.class);
        expect(subject.getName()).andReturn(name).anyTimes();
        expect(subject.getId()).andReturn(id).anyTimes();
        expect(subject.hasDbaRole()).andReturn(dba).anyTimes();
        expect(subject.isAuthenticated()).andReturn(true).anyTimes();
        expect(subject.hasGroup(anyString())).andAnswer(() -> memberOf.contains((String) getCurrentArgument(0))).anyTimes();
        replay(subject);
        return subject;
    }

    private static Subject dba() {
        return subject("admin", RealmImpl.ADMIN_ACCOUNT_ID, true, SecurityManager.DBA_GROUP);
    }

    /** A user who is a member of the group the distribution's conf.xml names. */
    private static Subject member() {
        return subject("member", SOME_USER_ID + 1, false, "users", NETWORK);
    }

    /** A user who is logged in, not a member of that group. */
    private static Subject user() {
        return subject("user", SOME_USER_ID, false, "users");
    }

    private static Subject guest() {
        // the REST server and XML-RPC log guest in, so guest counts as authenticated to Subject
        return subject("guest", RealmImpl.GUEST_ACCOUNT_ID, false, SecurityManager.GUEST_GROUP);
    }

    static Stream<NetworkAccessGroup> settings() {
        return Stream.of(NetworkAccessGroup.DBA_ONLY, NetworkAccessGroup.parse(NETWORK), NetworkAccessGroup.parse("guest"), NetworkAccessGroup.parse(""),
                NetworkAccessGroup.parse("no-such-group"));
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

    /**
     * A class loader as the server's: a directory, as {@code $EXIST_HOME/etc}, and a jar, as those in
     * {@code lib}. Each holds a module and a configuration file.
     */
    private static ClassLoader classPath(final Path directory) throws IOException {
        final Path etc = Files.createDirectories(directory.resolve("etc"));
        Files.write(etc.resolve("conf.xml"), "<exist/>".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(etc.resolve("webapp"));
        Files.write(etc.resolve("webapp/controller.xql"), "()".getBytes(StandardCharsets.UTF_8));
        final Path jar = directory.resolve("lib.jar");
        try (final JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (final String entry : new String[] {"org/example/lib.xqm", "org/example/settings.properties"}) {
                out.putNextEntry(new JarEntry(entry));
                out.write("()".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return new URLClassLoader(new URL[] {etc.toUri().toURL(), jar.toUri().toURL()}, null);
    }

    private static Location classifyWith(final ClassLoader classLoader, final String location) {
        final Thread thread = Thread.currentThread();
        final ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(classLoader);
        try {
            return ExternalAccess.classify(location);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Test
    void xqueryModuleInAJarIsAModuleForEverybody(@TempDir final Path directory) throws IOException {
        final ClassLoader classLoader = classPath(directory);
        assertThat(classifyWith(classLoader, "resource:org/example/lib.xqm")).isEqualTo(Location.CLASSPATH_MODULE);
        assertThat(classifyWith(classLoader, "resource:/org/example/lib.xqm")).isEqualTo(Location.CLASSPATH_MODULE);
        assertThat(classifyWith(classLoader, "RESOURCE:org/example/lib.xqm")).isEqualTo(Location.CLASSPATH_MODULE);
        // not found: left to fail as not found, and nothing is told about the configuration
        assertThat(classifyWith(classLoader, "resource:org/example/missing.xql")).isEqualTo(Location.CLASSPATH_MODULE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "resource:conf.xml",
            "resource:/conf.xml",
            "resource:webapp/controller.xql",
            "resource:org/example/settings.properties",
            "resource:org/example/../../conf.xml",
            "resource:missing.xml"
    })
    void restOfTheClassPathIsNotForEverybody(final String location, @TempDir final Path directory) throws IOException {
        assertThat(classifyWith(classPath(directory), location)).isEqualTo(Location.CLASSPATH);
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
    @MethodSource("settings")
    void databaseIsLeftToResourcePermissions(final NetworkAccessGroup networkAccessGroup) {
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.DATABASE, mode)).isTrue();
        }
    }

    @ParameterizedTest
    @MethodSource("settings")
    void classpathIsReadOnly(final NetworkAccessGroup networkAccessGroup) {
        assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.CLASSPATH_MODULE, Mode.READ)).isTrue();
        assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.CLASSPATH_MODULE, Mode.WRITE)).isFalse();
        assertThat(ExternalAccess.isAllowed(dba(), networkAccessGroup, Location.CLASSPATH_MODULE, Mode.WRITE)).isFalse();
        assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.CLASSPATH, Mode.READ)).isFalse();
        assertThat(ExternalAccess.isAllowed(member(), networkAccessGroup, Location.CLASSPATH, Mode.READ)).isFalse();
        assertThat(ExternalAccess.isAllowed(dba(), networkAccessGroup, Location.CLASSPATH, Mode.READ)).isTrue();
        assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.CLASSPATH, Mode.WRITE)).isFalse();
        assertThat(ExternalAccess.isAllowed(dba(), networkAccessGroup, Location.CLASSPATH, Mode.WRITE)).isFalse();
    }

    @ParameterizedTest
    @MethodSource("settings")
    void fileSystemIsDbaOnlyWhateverNetworkAccessGroupIs(final NetworkAccessGroup networkAccessGroup) {
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(dba(), networkAccessGroup, Location.FILE_SYSTEM, mode)).isTrue();
            assertThat(ExternalAccess.isAllowed(member(), networkAccessGroup, Location.FILE_SYSTEM, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(user(), networkAccessGroup, Location.FILE_SYSTEM, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.FILE_SYSTEM, mode)).isFalse();
        }
    }

    @ParameterizedTest
    @MethodSource("settings")
    void dbaAlwaysReachesTheNetwork(final NetworkAccessGroup networkAccessGroup) {
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(dba(), networkAccessGroup, Location.REMOTE, mode)).isTrue();
        }
    }

    @Test
    void membersOfTheNamedGroupReachTheNetwork() {
        // reading from and sending to a remote URL are decided alike
        final NetworkAccessGroup network = NetworkAccessGroup.parse(NETWORK);
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(member(), network, Location.REMOTE, mode)).isTrue();
            assertThat(ExternalAccess.isAllowed(user(), network, Location.REMOTE, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(guest(), network, Location.REMOTE, mode)).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dba", "DBA", "guest", "Guest", "", "   ", "no-such-group"})
    void withoutAUsableGroupOnlyDbaReachesTheNetwork(final String value) {
        final NetworkAccessGroup networkAccessGroup = NetworkAccessGroup.parse(value);
        for (final Mode mode : Mode.values()) {
            assertThat(ExternalAccess.isAllowed(member(), networkAccessGroup, Location.REMOTE, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(user(), networkAccessGroup, Location.REMOTE, mode)).isFalse();
            assertThat(ExternalAccess.isAllowed(guest(), networkAccessGroup, Location.REMOTE, mode)).isFalse();
        }
    }

    @Test
    void guestAddedToTheNamedGroupReachesTheNetwork() {
        // naming the guest group is refused; making guest a member of the named group is a deliberate choice
        final Subject guestInPublic = subject("guest", RealmImpl.GUEST_ACCOUNT_ID, false, SecurityManager.GUEST_GROUP, "public");
        assertThat(ExternalAccess.isAllowed(guestInPublic, NetworkAccessGroup.parse("public"), Location.REMOTE, Mode.READ)).isTrue();
        assertThat(ExternalAccess.isAllowed(guestInPublic, NetworkAccessGroup.parse(NETWORK), Location.REMOTE, Mode.READ)).isFalse();
    }

    @Test
    void networkDenialIsLoggedWithTheUserButNotTheTarget() {
        final List<String> messages = new ArrayList<>();
        final AbstractAppender appender = new AbstractAppender("network-denial-capture", null, null, false, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel() == Level.ERROR) {
                    messages.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        final Logger logger = (Logger) LogManager.getLogger(ExternalAccess.class);
        final Level level = logger.getLevel();
        logger.addAppender(appender);
        logger.setLevel(Level.ERROR);
        try {
            assertThatThrownBy(() -> ExternalAccess.check(user(), NetworkAccessGroup.parse(NETWORK), "http://me:secret@example.com/", Mode.READ))
                    .isInstanceOf(PermissionDeniedException.class);
        } finally {
            logger.setLevel(level);
            logger.removeAppender(appender);
        }
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0)).startsWith("Permission denied: network access").contains("'user'").doesNotContain("secret");
    }

    @ParameterizedTest
    @MethodSource("settings")
    void networkDenialIsTheSameWhateverTheReason(final NetworkAccessGroup networkAccessGroup) {
        // neither the setting, nor the group, nor the user, nor the target
        for (final Subject subject : Arrays.asList(guest(), user())) {
            for (final Mode mode : Mode.values()) {
                for (final String target : Arrays.asList("http://example.com/", "ftp://example.com/x", "xmldb:exist://example.com/db")) {
                    assertThatThrownBy(() -> ExternalAccess.check(subject, networkAccessGroup, target, mode))
                            .isInstanceOf(PermissionDeniedException.class)
                            .hasMessage("Permission denied: network access")
                            .hasNoCause();
                }
            }
        }
    }

    @Test
    void checkDeniesWithoutEchoingTheTarget() {
        assertThatThrownBy(() -> ExternalAccess.check(guest(), NetworkAccessGroup.parse(NETWORK), URI.create("FILE:///etc/passwd"), Mode.READ))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'guest' is not allowed to read from the file system");
        assertThatThrownBy(() -> ExternalAccess.check(member(), NetworkAccessGroup.parse(NETWORK), URI.create("file:///opt/exist/lib/evil.jar"), Mode.WRITE))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'member' is not allowed to write to the file system");
        assertThatThrownBy(() -> ExternalAccess.check(user(), NetworkAccessGroup.parse(NETWORK), URI.create("http://example.com/sheet.xsl"), Mode.READ))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("Permission denied: network access");
        assertThatThrownBy(() -> ExternalAccess.check(dba(), NetworkAccessGroup.parse(NETWORK), URI.create("resource:org/exist/x.xq"), Mode.WRITE))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'admin' is not allowed to write to the class path");
    }

    @Test
    void checkAllows() {
        assertThatCode(() -> ExternalAccess.check(dba(), NetworkAccessGroup.DBA_ONLY, Paths.get("/etc/passwd").toUri(), Mode.READ)).doesNotThrowAnyException();
        assertThatCode(() -> ExternalAccess.check(guest(), NetworkAccessGroup.DBA_ONLY, URI.create("xmldb:exist:///db/x.xml"), Mode.WRITE)).doesNotThrowAnyException();
        assertThatCode(() -> ExternalAccess.check(member(), NetworkAccessGroup.parse(NETWORK), URI.create("http://example.com/x.xml"), Mode.READ)).doesNotThrowAnyException();
    }

    @Test
    void parseNetworkAccessGroup() {
        assertThat(NetworkAccessGroup.parse("system-network")).isEqualTo(new NetworkAccessGroup("system-network"));
        assertThat(NetworkAccessGroup.parse(" system-network ")).isEqualTo(new NetworkAccessGroup("system-network"));
        assertThat(NetworkAccessGroup.parse("Network")).isEqualTo(new NetworkAccessGroup("Network"));
        assertThat(NetworkAccessGroup.parse("dba")).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.parse("DBA")).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.parse("guest")).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.parse("GUEST")).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.parse("")).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.parse(null)).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.from(null)).isEqualTo(NetworkAccessGroup.DBA_ONLY);
        assertThat(NetworkAccessGroup.DBA_ONLY.configValue()).isEqualTo("dba");
        assertThat(NetworkAccessGroup.parse("system-network").configValue()).isEqualTo("system-network");
    }
}
