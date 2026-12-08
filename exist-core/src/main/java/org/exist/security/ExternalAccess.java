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
import java.nio.file.Path;
import java.util.Locale;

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
 *     <li>{@link Location#CLASSPATH}: may be read, never written.</li>
 *     <li>{@link Location#FILE_SYSTEM}: DBA only, for reading and for writing.</li>
 *     <li>{@link Location#REMOTE}: DBA only by default; reading can be opened up with the
 *     {@code url-access} attribute of {@code <xquery>} in conf.xml, see {@link UrlAccess}.
 *     Writing stays DBA only.</li>
 * </ul>
 */
public final class ExternalAccess {

    private static final Logger LOG = LogManager.getLogger(ExternalAccess.class);

    public static final String URL_ACCESS_ATTRIBUTE = "url-access";
    public static final String PROPERTY_URL_ACCESS = "xquery.url-access";

    private static final String SCHEME_FILE = "file";
    private static final String SCHEME_JAR = "jar";
    private static final String SCHEME_RESOURCE = "resource";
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
        /** A resource on the class path of the server. */
        CLASSPATH,
        /** The file system of the server. */
        FILE_SYSTEM,
        /** Anything else: a URL the server has to connect to, including another database instance. */
        REMOTE
    }

    /**
     * Who may let the server connect to a remote URL, to read from it or to send data to it: the
     * {@code url-access} attribute of {@code <xquery>} in conf.xml. Members of the dba group always
     * may. The file system of the server is not covered: it is for members of the dba group only.
     */
    public enum UrlAccess {
        /** Only members of the dba group. */
        DBA("dba"),
        /** Any user who is logged in; not guest. */
        AUTHENTICATED("authenticated"),
        /** Everybody, including guest. */
        ALL("all");

        public static final UrlAccess DEFAULT = AUTHENTICATED;

        private final String configValue;

        UrlAccess(final String configValue) {
            this.configValue = configValue;
        }

        public String configValue() {
            return configValue;
        }

        /**
         * Parse the value of the {@code url-access} attribute.
         *
         * @param value the attribute value
         *
         * @return the setting, or null if the value is missing or not a known setting
         */
        public static @Nullable UrlAccess parse(@Nullable final String value) {
            if (value != null) {
                for (final UrlAccess urlAccess : values()) {
                    if (urlAccess.configValue.equalsIgnoreCase(value.trim())) {
                        return urlAccess;
                    }
                }
                LOG.warn("Unknown {} value '{}', using the default '{}'", URL_ACCESS_ATTRIBUTE, value, DEFAULT.configValue);
            }
            return null;
        }

        /**
         * The setting of the given configuration.
         *
         * @param config the database configuration, or null for the default
         *
         * @return the configured setting
         */
        public static UrlAccess from(@Nullable final Configuration config) {
            final Object urlAccess = config != null ? config.getProperty(PROPERTY_URL_ACCESS) : null;
            if (urlAccess instanceof UrlAccess) {
                return (UrlAccess) urlAccess;
            }
            return DEFAULT;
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
                return Location.CLASSPATH;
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
     * @param urlAccess who may let the server fetch a remote URL
     * @param location where the resource is
     * @param mode what the user is about to do with it
     *
     * @return true if the access is allowed
     */
    public static boolean isAllowed(final Subject subject, final UrlAccess urlAccess, final Location location, final Mode mode) {
        switch (location) {
            case DATABASE:
                return true;
            case CLASSPATH:
                return mode == Mode.READ;
            case FILE_SYSTEM:
                return subject.hasDbaRole();
            case REMOTE:
            default:
                // reading from and sending to a remote URL are decided alike: both make the server connect
                return subject.hasDbaRole() || remoteAllowed(subject, urlAccess);
        }
    }

    private static boolean remoteAllowed(final Subject subject, final UrlAccess urlAccess) {
        switch (urlAccess) {
            case AUTHENTICATED:
                return subject.isAuthenticated() && subject.getId() != RealmImpl.GUEST_ACCOUNT_ID;
            case ALL:
                return true;
            case DBA:
            default:
                return false;
        }
    }

    /**
     * Check that the current user of the broker may access the URI.
     *
     * @param broker the broker, whose current subject is the user and whose configuration holds the
     *     {@code url-access} setting
     * @param uri the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the URI
     */
    public static void check(final DBBroker broker, final URI uri, final Mode mode) throws PermissionDeniedException {
        check(broker.getCurrentSubject(), UrlAccess.from(broker.getConfiguration()), uri, mode);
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
        check(broker.getCurrentSubject(), UrlAccess.from(broker.getConfiguration()), classify(location), location, mode);
    }

    /**
     * Check that a user may access the location.
     *
     * @param subject the user
     * @param urlAccess who may let the database read a remote URL
     * @param location the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the location
     */
    public static void check(final Subject subject, final UrlAccess urlAccess, final String location, final Mode mode) throws PermissionDeniedException {
        check(subject, urlAccess, classify(location), location, mode);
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
        check(broker.getCurrentSubject(), UrlAccess.DEFAULT, Location.FILE_SYSTEM, file.toString(), mode);
    }

    /**
     * Check that a user may access the URI.
     *
     * @param subject the user
     * @param urlAccess who may let the server fetch a remote URL
     * @param uri the absolute URI that is about to be read or written
     * @param mode what is about to be done with it
     *
     * @throws PermissionDeniedException if the user may not access the URI
     */
    public static void check(final Subject subject, final UrlAccess urlAccess, final URI uri, final Mode mode) throws PermissionDeniedException {
        check(subject, urlAccess, classify(uri), uri.toString(), mode);
    }

    private static void check(final Subject subject, final UrlAccess urlAccess, final Location location, final String target, final Mode mode) throws PermissionDeniedException {
        if (isAllowed(subject, urlAccess, location, mode)) {
            return;
        }

        LOG.debug("Denied user '{}' to {} {}", subject.getName(), mode == Mode.READ ? "read" : "write", target);

        final String action = mode == Mode.READ ? "read from" : "write to";
        final String where;
        switch (location) {
            case FILE_SYSTEM:
                where = "the file system";
                break;
            case CLASSPATH:
                where = "the class path";
                break;
            default:
                where = "a remote URL";
                break;
        }
        throw new PermissionDeniedException("User '" + subject.getName() + "' is not allowed to " + action + " " + where);
    }
}
