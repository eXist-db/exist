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
import org.exist.util.Configuration;

import javax.annotation.Nullable;

/**
 * Who may submit code to the database and have it executed: the text of an XQuery or of an
 * XUpdate which comes with a request, as opposed to a query which is stored in the database,
 * whose permissions decide who may execute it; and who may name, with a request for a
 * document, a stylesheet which the server then runs to transform it.
 *
 * Configured once for the database, with the {@code submission} attribute of {@code <xquery>},
 * of {@code <xupdate>} and of {@code <transformer>} in conf.xml, so that every interface which
 * accepts code answers the same: the REST server, the XML-RPC API, and an application which
 * evaluates what it is sent. Such an application asks {@link #xquery(Configuration)},
 * {@link #xupdate(Configuration)} or {@link #xsl(Configuration)}, then
 * {@link #isAllowed(Subject)} or {@link #check(Subject, String)}.
 *
 * The REST and the XML-RPC servlet can be restricted further with their
 * {@code xquery-submission}, {@code xupdate-submission} and {@code xsl-submission} parameters
 * in web.xml, see {@link #restrictedBy(Submission)}. A servlet never allows more than the
 * database.
 */
public enum Submission {
    /** Nobody may. */
    DISABLED("disabled"),
    /** Everybody may, including guest. */
    ENABLED("enabled"),
    /** Any user who is logged in; not guest. */
    AUTHENTICATED("authenticated");

    private static final Logger LOG = LogManager.getLogger(Submission.class);

    /** What applies when nothing is configured. */
    public static final Submission DEFAULT = AUTHENTICATED;

    /**
     * What applies when the setting has a value which is not known, such as a misspelt one: not
     * more than the administrator probably meant.
     */
    public static final Submission UNKNOWN = AUTHENTICATED;

    public static final String SUBMISSION_ATTRIBUTE = "submission";
    public static final String PROPERTY_XQUERY_SUBMISSION = "xquery.submission";
    public static final String PROPERTY_XUPDATE_SUBMISSION = "xupdate.submission";
    public static final String PROPERTY_XSL_SUBMISSION = "transformer.submission";

    private final String configValue;

    Submission(final String configValue) {
        this.configValue = configValue;
    }

    public String configValue() {
        return configValue;
    }

    /**
     * Parse the value of a {@code submission} attribute or parameter.
     *
     * @param value the value
     *
     * @return the setting, or null if the value is missing or not a known setting
     */
    public static @Nullable Submission parse(@Nullable final String value) {
        if (value != null) {
            for (final Submission submission : values()) {
                if (submission.configValue.equalsIgnoreCase(value.trim())) {
                    return submission;
                }
            }
            LOG.warn("Unknown {} value '{}'", SUBMISSION_ATTRIBUTE, value);
        }
        return null;
    }

    /**
     * Who may submit an XQuery.
     *
     * @param config the database configuration, or null for the default
     *
     * @return the configured setting
     */
    public static Submission xquery(@Nullable final Configuration config) {
        return from(config, PROPERTY_XQUERY_SUBMISSION);
    }

    /**
     * Who may submit an XUpdate.
     *
     * @param config the database configuration, or null for the default
     *
     * @return the configured setting
     */
    public static Submission xupdate(@Nullable final Configuration config) {
        return from(config, PROPERTY_XUPDATE_SUBMISSION);
    }

    /**
     * Who may name a stylesheet with a request and have the server run it.
     *
     * @param config the database configuration, or null for the default
     *
     * @return the configured setting
     */
    public static Submission xsl(@Nullable final Configuration config) {
        return from(config, PROPERTY_XSL_SUBMISSION);
    }

    private static Submission from(@Nullable final Configuration config, final String property) {
        final Object submission = config != null ? config.getProperty(property) : null;
        if (submission instanceof Submission) {
            return (Submission) submission;
        }
        return DEFAULT;
    }

    /**
     * What applies to an interface which has a setting of its own: the stricter of the two, so
     * that the setting of the database is a limit which no interface can lift.
     *
     * @param other the setting of the interface, or null if it has none
     *
     * @return this setting, or the other one if it allows less
     */
    public Submission restrictedBy(@Nullable final Submission other) {
        return other != null && other.rank() < rank() ? other : this;
    }

    /**
     * @return how much the setting allows; a higher rank allows everything a lower one does
     */
    private int rank() {
        switch (this) {
            case DISABLED:
                return 0;
            case AUTHENTICATED:
                return 1;
            case ENABLED:
            default:
                return 2;
        }
    }

    /**
     * @param subject the user who submits
     *
     * @return true if the user may
     */
    public boolean isAllowed(@Nullable final Subject subject) {
        switch (this) {
            case DISABLED:
                return false;
            case ENABLED:
                return true;
            case AUTHENTICATED:
            default:
                return subject != null && subject.isAuthenticated() && subject.getId() != RealmImpl.GUEST_ACCOUNT_ID;
        }
    }

    /**
     * @param subject the user who submits
     * @param what what is submitted, for the message, e.g. "XQuery"
     *
     * @throws PermissionDeniedException if the user may not
     */
    public void check(@Nullable final Subject subject, final String what) throws PermissionDeniedException {
        if (!isAllowed(subject)) {
            throw new PermissionDeniedException("User '" + (subject == null ? "unknown" : subject.getName())
                    + "' is not allowed to submit " + what + " for execution");
        }
    }
}
