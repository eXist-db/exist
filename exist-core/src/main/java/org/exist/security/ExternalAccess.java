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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.security.internal.RealmImpl;
import org.exist.storage.DBBroker;
import org.exist.util.Configuration;
import org.exist.xmldb.XmldbURI;

import javax.annotation.Nullable;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The one place that decides whether a user may reach a resource outside the database: a file on
 * the server's file system, or a URL the server would fetch on the user's behalf.
 *
 * Code that is about to read from, or write to, a location which a user supplied (directly, or
 * indirectly through a stylesheet, a query or a document) calls {@link #check(DBBroker, URI, Mode)}
 * with the <strong>absolute</strong> URI before it opens anything. The decision is made on the URI
 * itself, never on the kind of object a factory happened to create for it, so that a different
 * spelling of the same location cannot select a different rule.
 *
 * The rules are:
 * <ul>
 *     <li>{@link Location#DATABASE}: allowed here; the permissions of the resource decide.</li>
 *     <li>{@link Location#CLASSPATH_MODULE}: may be read, never written.</li>
 *     <li>{@link Location#CLASSPATH}: DBA only, for reading; never written.</li>
 *     <li>{@link Location#FILE_SYSTEM}: DBA only, for reading and for writing.</li>
 *     <li>{@link Location#REMOTE}: members of the dba group, and members of the group named by
 *     the {@code network-access-group} attribute of {@code <xquery>} in conf.xml, see {@link NetworkAccessGroup}.
 *     Reading from and sending to a remote URL are decided alike.</li>
 * </ul>
 *
 * <h2>Extensions which access the network</h2>
 * Every extension that makes the server open a connection on behalf of a user, whatever the protocol, has to ask
 * here <strong>before</strong> it connects, resolves a host name or hands the address to a library which does:
 * <ul>
 *     <li>A function of an XQuery module calls
 *     {@link org.exist.xquery.modules.ModuleUtils#checkNetworkAccess(org.exist.xquery.Expression, org.exist.xquery.XQueryContext)},
 *     which raises the denial as an XQuery error.</li>
 *     <li>For a URL, call {@link #check(DBBroker, URI, Mode)}.</li>
 *     <li>For anything which is not a URL, such as a socket, a mail server, a directory or a database connection,
 *     call {@link #checkNetwork(DBBroker)}.</li>
 * </ul>
 * A denial is reported with {@link #NETWORK_ACCESS_DENIED}, whatever the reason. Pass that message on as it is. Never
 * add why the user was denied: the setting, the name of the group and who is in it are not for the user to know.
 */
public final class ExternalAccess {

    private static final Logger LOG = LogManager.getLogger(ExternalAccess.class);

    public static final String NETWORK_ACCESS_GROUP_ATTRIBUTE = "network-access-group";
    public static final String PROPERTY_NETWORK_ACCESS_GROUP = "xquery.network-access-group";

    /**
     * What a user is told who may not access the network. It is the same for every user, every protocol and every
     * setting, and so does not disclose how the database is configured.
     * The log has the same text together with the name of the user, for the administrator.
     */
    public static final String NETWORK_ACCESS_DENIED = "Permission denied: network access";

    /** The URI scheme of the file system of the server. */
    public static final String SCHEME_FILE = "file";
    private static final String SCHEME_JAR = "jar";
    private static final String SCHEME_RESOURCE = "resource";
    private static final List<String> XQUERY_MODULE_EXTENSIONS = Arrays.asList(".xq", ".xql", ".xqm", ".xquery");
    private static final String JAR_ENTRY_SEPARATOR = "!/";

    private ExternalAccess() {
    }

    /**
     * What the caller is about to do with the location.
     */
    public enum Mode {
        READ,
        WRITE
    }

    /**
     * Where a URI points to.
     */
    public enum Location {
        /** A resource or collection of this database instance. */
        DATABASE,
        /**
         * An XQuery module inside a jar on the class path of the server, such as the XQSuite library: code
         * which ships with eXist-db or an extension, and which anybody may import.
         */
        CLASSPATH_MODULE,
        /**
         * Anything else on the class path of the server. The class path includes {@code $EXIST_HOME/etc},
         * which holds the configuration of the installation ({@code conf.xml}, the backup settings, the
         * Jetty and keystore settings, the controller of the web application), and the jars an
         * administrator added, which may hold settings of their own.
         */
        CLASSPATH,
        /** The file system of the server. */
        FILE_SYSTEM,
        /** Anything else: a URL the server has to connect to, including another database instance. */
        REMOTE
    }

    /**
     * Who may let the server connect to a remote URL, to read from it or to send data to it: the
     * members of the group named by the {@code network-access-group} attribute of {@code <xquery>} in
     * conf.xml. Members of the dba group always may. The file system of the server is not covered:
     * it is for members of the dba group only.
     *
     * Without a usable group name nobody but the members of the dba group may: when the attribute
     * is missing or empty, when it names {@code dba}, and when it names {@code guest}, which would
     * open the network to every anonymous caller. A group that does not exist has no members, so
     * it also leaves the network to the dba group; the internal realm creates the configured group
     * at startup, see {@link RealmImpl}.
     *
     * The decision is about who asks, not where to: a member may let the server connect to any
     * address, also to one on the server itself or on its local network.
     */
    public static final class NetworkAccessGroup {

        /** The group the distribution's conf.xml names. */
        public static final String DEFAULT_GROUP = "system-network";

        /** Only members of the dba group. */
        public static final NetworkAccessGroup DBA_ONLY = new NetworkAccessGroup(null);

        /** What applies when conf.xml does not say. */
        public static final NetworkAccessGroup DEFAULT = DBA_ONLY;

        @Nullable private final String group;

        /**
         * @param group the name of the group whose members may, or null for members of the dba group only
         */
        public NetworkAccessGroup(@Nullable final String group) {
            this.group = group;
        }

        /**
         * @return the name of the group whose members may, or null for members of the dba group only
         */
        public @Nullable String group() {
            return group;
        }

        /**
         * Whether the user is a member of the configured group. Membership of the dba group is
         * checked by the caller.
         *
         * @param subject the user, with the effective user and group of a setuid or setgid query
         *
         * @return true if a group is configured and the user is a member of it
         */
        public boolean allows(final Subject subject) {
            return group != null && subject.hasGroup(group);
        }

        /**
         * The value as written in conf.xml.
         *
         * @return the group name, {@code dba} for members of the dba group only
         */
        public String configValue() {
            return group != null ? group : SecurityManager.DBA_GROUP;
        }

        /**
         * Parse the value of the {@code network-access-group} attribute.
         *
         * @param value the attribute value
         *
         * @return the setting; {@link #DBA_ONLY} for an empty value, {@code dba} and {@code guest}
         */
        public static NetworkAccessGroup parse(@Nullable final String value) {
            final String name = value == null ? "" : value.trim();
            if (name.isEmpty()) {
                LOG.warn("Empty {} in conf.xml: only members of the dba group may connect to remote URLs", NETWORK_ACCESS_GROUP_ATTRIBUTE);
                return DBA_ONLY;
            }
            if (name.equalsIgnoreCase(SecurityManager.GUEST_GROUP)) {
                LOG.warn("{}=\"{}\" in conf.xml would let anonymous callers connect to remote URLs: only members of the dba group may",
                        NETWORK_ACCESS_GROUP_ATTRIBUTE, name);
                return DBA_ONLY;
            }
            if (name.equalsIgnoreCase(SecurityManager.DBA_GROUP)) {
                return DBA_ONLY;
            }
            return new NetworkAccessGroup(name);
        }

        /**
         * The setting of the given configuration.
         *
         * @param config the database configuration, or null for the default
         *
         * @return the configured setting
         */
        public static NetworkAccessGroup from(@Nullable final Configuration config) {
            final Object networkAccessGroup = config != null ? config.getProperty(PROPERTY_NETWORK_ACCESS_GROUP) : null;
            if (networkAccessGroup instanceof NetworkAccessGroup) {
                return (NetworkAccessGroup) networkAccessGroup;
            }
            return DEFAULT;
        }

        @Override
        public boolean equals(final Object other) {
            return other instanceof NetworkAccessGroup && Objects.equals(group, ((NetworkAccessGroup) other).group);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(group);
        }

        @Override
        public String toString() {
            return configValue();
        }
    }

    /**
     * Determine where a URI points to.
     *
     * The scheme is compared without regard to case. A URI without a scheme is a resource of this
     * database, the same as with {@code xmldb:exist://} in front of it: {@code /db} is the root
     * collection, not a directory, and {@code ..} cannot leave it. Code that reads such a URI must
     * therefore read it from the database and never hand it to the file system. A {@code jar:} URI
     * points to where its archive is. A scheme of one letter is the drive letter of a Windows
     * path, with or without a path separator after the colon.
     *
     * @param uri the URI, which should be absolute
     *
     * @return the location
     */
    public static Location classify(final URI uri) {
        final String scheme = uri.getScheme();
        if (scheme == null) {
            return Location.DATABASE;
        }
        if (scheme.length() == 1) {
            // a Windows drive letter: C:/Windows/win.ini and the drive-relative C:win.ini are paths
            // which parse as a URI with the scheme "C"; C:\Windows\win.ini is not a valid URI at all
            return Location.FILE_SYSTEM;
        }

        switch (scheme.toLowerCase(Locale.ROOT)) {
            case SCHEME_FILE:
                return Location.FILE_SYSTEM;
            case SCHEME_RESOURCE:
                return classifyClassPath(uri);
            case XmldbURI.XMLDB_SCHEME:
                return classifyXmldb(uri);
            case SCHEME_JAR:
                return classifyJar(uri);
            default:
                return Location.REMOTE;
        }
    }

    /**
     * Determine where a location points to, see {@link #classify(URI)}.
     *
     * @param location the location; one that is not a valid URI, such as a Windows path with
     *     backslashes, is taken to be a path on the file system
     *
     * @return the location
     */
    public static Location classify(final String location) {
        try {
            return classify(new URI(location.trim()));
        } catch (final URISyntaxException e) {
            return Location.FILE_SYSTEM;
        }
    }

    /**
     * {@code xmldb:exist:///db/x} and {@code xmldb:exist://embedded-eXist-server/db/x} are this
     * database; {@code xmldb:exist://host:8080/exist/xmlrpc/db/x} is another one.
     */
    private static Location classifyXmldb(final URI uri) {
        try {
            final URI instanceUri = new URI(uri.getRawSchemeSpecificPart());
            final String authority = instanceUri.getRawAuthority();
            if (authority == null || authority.isEmpty() || XmldbURI.EMBEDDED_SERVER_AUTHORITY.equals(authority)) {
                return Location.DATABASE;
            }
        } catch (final URISyntaxException e) {
            LOG.debug("Not a valid xmldb URI, treating it as remote: {}", uri);
        }
        return Location.REMOTE;
    }

    /**
     * {@code resource:org/exist/xquery/lib/xqsuite/xqsuite.xql} is a module anybody may import: its name is
     * that of an XQuery module and the class loader finds it inside a jar. Anything else on the class path
     * is {@link Location#CLASSPATH}: a configuration file in {@code $EXIST_HOME/etc}, a module in a
     * directory on the class path, or any other file in a jar.
     *
     * The name is resolved as {@link org.exist.source.ClassLoaderSource} resolves it, so the decision is
     * made on what would be opened. A module name which the class loader does not find is left to
     * fail as not found.
     */
    private static Location classifyClassPath(final URI uri) {
        String name = uri.getRawSchemeSpecificPart();
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        if (!isXQueryModuleName(name)) {
            return Location.CLASSPATH;
        }
        final ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        final URL url = classLoader == null ? null : classLoader.getResource(name);
        if (url == null || SCHEME_JAR.equalsIgnoreCase(url.getProtocol())) {
            return Location.CLASSPATH_MODULE;
        }
        return Location.CLASSPATH;
    }

    private static boolean isXQueryModuleName(final String name) {
        final String lowerCase = name.toLowerCase(Locale.ROOT);
        for (final String extension : XQUERY_MODULE_EXTENSIONS) {
            if (lowerCase.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    private static Location classifyJar(final URI uri) {
        final String archive = uri.getRawSchemeSpecificPart();
        final int separator = archive.indexOf(JAR_ENTRY_SEPARATOR);
        try {
            final URI archiveUri = new URI(separator == -1 ? archive : archive.substring(0, separator));
            if (archiveUri.getScheme() != null && classify(archiveUri) == Location.FILE_SYSTEM) {
                return Location.FILE_SYSTEM;
            }
        } catch (final URISyntaxException e) {
            LOG.debug("Not a valid jar URI, treating it as remote: {}", uri);
        }
        return Location.REMOTE;
    }

    /**
     * Decide whether a user may access a location.
     *
     * @param subject the user
     * @param networkAccessGroup who may let the server fetch a remote URL
     * @param location where the resource is
     * @param mode what the user is about to do with it
     *
     * @return true if the access is allowed
     */
    public static boolean isAllowed(final Subject subject, final NetworkAccessGroup networkAccessGroup, final Location location, final Mode mode) {
        switch (location) {
            case DATABASE:
                return true;
            case CLASSPATH_MODULE:
                return mode == Mode.READ;
            case CLASSPATH:
                return mode == Mode.READ && subject.hasDbaRole();
            case FILE_SYSTEM:
                return subject.hasDbaRole();
            case REMOTE:
            default:
                // reading from and sending to a remote URL are decided alike: both make the server connect
                return subject.hasDbaRole() || networkAccessGroup.allows(subject);
        }
    }

    /**
     * Check that the current user of the broker may let the server access the network. This is the method to call
     * before opening a connection which is not described by a URL; for a URL use {@link #check(DBBroker, URI, Mode)}.
     *
     * @param broker the broker, whose current subject is the user and whose configuration holds the
     *     {@code network-access-group} setting
     *
     * @throws PermissionDeniedException with the message {@link #NETWORK_ACCESS_DENIED}, if the user may not
     */
    public static void checkNetwork(final DBBroker broker) throws PermissionDeniedException {
        check(broker.getCurrentSubject(), NetworkAccessGroup.from(broker.getConfiguration()), Location.REMOTE, "the network", Mode.WRITE);
    }

    /**
     * Check that the current user of the broker may access the URI.
     *
     * @param broker the broker, whose current subject is the user and whose configuration holds the
     *     {@code network-access-group} setting
     * @param uri the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the URI
     */
    public static void check(final DBBroker broker, final URI uri, final Mode mode) throws PermissionDeniedException {
        check(broker.getCurrentSubject(), NetworkAccessGroup.from(broker.getConfiguration()), uri, mode);
    }

    /**
     * Check that the current user of the broker may access the location, see
     * {@link #check(DBBroker, URI, Mode)}.
     *
     * @param broker the broker
     * @param location the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the location
     */
    public static void check(final DBBroker broker, final String location, final Mode mode) throws PermissionDeniedException {
        check(broker.getCurrentSubject(), NetworkAccessGroup.from(broker.getConfiguration()), classify(location), location, mode);
    }

    /**
     * Check that a user may access the location.
     *
     * @param subject the user
     * @param networkAccessGroup who may let the database read a remote URL
     * @param location the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the location
     */
    public static void check(final Subject subject, final NetworkAccessGroup networkAccessGroup, final String location, final Mode mode) throws PermissionDeniedException {
        check(subject, networkAccessGroup, classify(location), location, mode);
    }

    /**
     * Check that the current user of the broker may access the file.
     *
     * @param broker the broker
     * @param file the file or directory that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the file system
     */
    public static void check(final DBBroker broker, final Path file, final Mode mode) throws PermissionDeniedException {
        check(broker.getCurrentSubject(), NetworkAccessGroup.DEFAULT, Location.FILE_SYSTEM, file.toString(), mode);
    }

    /**
     * Check that a user may access the URI.
     *
     * @param subject the user
     * @param networkAccessGroup who may let the server fetch a remote URL
     * @param uri the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the URI
     */
    public static void check(final Subject subject, final NetworkAccessGroup networkAccessGroup, final URI uri, final Mode mode) throws PermissionDeniedException {
        check(subject, networkAccessGroup, classify(uri), uri.toString(), mode);
    }

    private static void check(final Subject subject, final NetworkAccessGroup networkAccessGroup, final Location location, final String target, final Mode mode) throws PermissionDeniedException {
        if (isAllowed(subject, networkAccessGroup, location, mode)) {
            return;
        }

        LOG.debug("Denied user '{}' to {} {}", subject.getName(), mode == Mode.READ ? "read" : "write", target);

        if (location == Location.REMOTE) {
            // the administrator finds here what the user is not told; the target may hold credentials, so it is not logged here
            LOG.error("{}: user '{}' is neither a dba nor allowed by {} in conf.xml", NETWORK_ACCESS_DENIED, subject.getName(), NETWORK_ACCESS_GROUP_ATTRIBUTE);
            throw new PermissionDeniedException(NETWORK_ACCESS_DENIED);
        }

        final String action = mode == Mode.READ ? "read from" : "write to";
        final String where;
        switch (location) {
            case FILE_SYSTEM:
                where = "the file system";
                break;
            case CLASSPATH:
            case CLASSPATH_MODULE:
                where = "the class path";
                break;
            default:
                throw new IllegalStateException("Already handled: " + location);
        }
        throw new PermissionDeniedException("User '" + subject.getName() + "' is not allowed to " + action + " " + where);
    }
}
