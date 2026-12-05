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

import org.exist.http.servlets.EXistServlet.FeatureEnabled;
import org.exist.security.internal.RealmImpl;
import org.exist.util.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;

class SubmissionTest {

    private static Subject subject(final String name, final int id, final boolean authenticated) {
        final Subject subject = createNiceMock(Subject.class);
        expect(subject.getName()).andReturn(name).anyTimes();
        expect(subject.getId()).andReturn(id).anyTimes();
        expect(subject.isAuthenticated()).andReturn(authenticated).anyTimes();
        replay(subject);
        return subject;
    }

    @ParameterizedTest(name = "{0}: user {1}, guest {2}, not logged in {3}")
    @CsvSource({
            "DISABLED,      false, false, false",
            "ENABLED,       true,  true,  true",
            "AUTHENTICATED, true,  false, false",
    })
    void whoMaySubmit(final Submission submission, final boolean user, final boolean guest, final boolean notLoggedIn) {
        assertThat(submission.isAllowed(subject("user", 42, true))).isEqualTo(user);
        assertThat(submission.isAllowed(subject("guest", RealmImpl.GUEST_ACCOUNT_ID, true))).isEqualTo(guest);
        assertThat(submission.isAllowed(subject("user", 42, false))).isEqualTo(notLoggedIn);
        assertThat(submission.isAllowed(null)).isEqualTo(submission == Submission.ENABLED);
    }

    @Test
    void check() {
        assertThatCode(() -> Submission.AUTHENTICATED.check(subject("user", 42, true), "XQuery")).doesNotThrowAnyException();
        assertThatThrownBy(() -> Submission.AUTHENTICATED.check(subject("guest", RealmImpl.GUEST_ACCOUNT_ID, true), "XQuery"))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'guest' is not allowed to submit XQuery for execution");
    }

    @Test
    void parse() {
        assertThat(Submission.parse("disabled")).isEqualTo(Submission.DISABLED);
        assertThat(Submission.parse("enabled")).isEqualTo(Submission.ENABLED);
        assertThat(Submission.parse(" Authenticated ")).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.parse("everyone")).isNull();
        assertThat(Submission.parse(null)).isNull();
    }

    @Test
    void restrictedWithoutConfiguration() {
        assertThat(Submission.xquery(null)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xupdate(null)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xsl(null)).isEqualTo(Submission.AUTHENTICATED);
    }

    @ParameterizedTest(name = "database {0}, servlet {1}: {2}")
    @CsvSource({
            "ENABLED,       ENABLED,       ENABLED",
            "ENABLED,       AUTHENTICATED, AUTHENTICATED",
            "ENABLED,       DISABLED,      DISABLED",
            "AUTHENTICATED, ENABLED,       AUTHENTICATED",
            "AUTHENTICATED, AUTHENTICATED, AUTHENTICATED",
            "AUTHENTICATED, DISABLED,      DISABLED",
            "DISABLED,      ENABLED,       DISABLED",
            "DISABLED,      AUTHENTICATED, DISABLED",
            "DISABLED,      DISABLED,      DISABLED",
    })
    void aServletCanOnlyRestrict(final Submission database, final Submission servlet, final Submission expected) {
        assertThat(database.restrictedBy(servlet)).isEqualTo(expected);
    }

    @Test
    void aServletWithoutASettingFollowsTheDatabase() {
        for (final Submission database : Submission.values()) {
            assertThat(database.restrictedBy(null)).isEqualTo(database);
        }
    }

    @Test
    void forAServlet() {
        assertThat(FeatureEnabled.of(Submission.DISABLED)).isEqualTo(FeatureEnabled.FALSE);
        assertThat(FeatureEnabled.of(Submission.ENABLED)).isEqualTo(FeatureEnabled.TRUE);
        assertThat(FeatureEnabled.of(Submission.AUTHENTICATED)).isEqualTo(FeatureEnabled.AUTHENTICATED_USERS_ONLY);
    }

    /**
     * The conf.xml of the tests, with every submission attribute replaced.
     */
    private static Configuration configuration(final Path existHomeDir, final String xquery, final String xupdate, final String transformer) throws Exception {
        final String canonical;
        try (InputStream in = SubmissionTest.class.getResourceAsStream("/conf.xml")) {
            canonical = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        final String conf = canonical
                .replaceAll("\\ssubmission=\"[^\"]*\"", "")
                .replaceFirst("<xquery ", "<xquery " + xquery + " ")
                .replaceFirst("<xupdate ", "<xupdate " + xupdate + " ")
                // the element itself, not the example in the comment before it
                .replaceFirst("(?m)^(\\s{1,4})<transformer ", "$1<transformer " + transformer + " ");
        final Path file = existHomeDir.resolve("test-conf.xml");
        Files.writeString(file, conf, StandardCharsets.UTF_8);
        return new Configuration(file.toString(), Optional.of(existHomeDir));
    }

    @Test
    void restrictedUnlessConfigured(@TempDir final Path existHomeDir) throws Exception {
        final Configuration configuration = configuration(existHomeDir, "", "", "");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xupdate(configuration)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    void configuredForEachOnItsOwn(@TempDir final Path existHomeDir) throws Exception {
        final Configuration configuration = configuration(existHomeDir, "submission=\"enabled\"", "submission=\"disabled\"", "");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.ENABLED);
        assertThat(Submission.xupdate(configuration)).isEqualTo(Submission.DISABLED);
        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    void stylesheetConfiguredOnItsOwn(@TempDir final Path existHomeDir) throws Exception {
        final Configuration configuration = configuration(existHomeDir, "", "", "submission=\"enabled\"");

        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.ENABLED);
        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    void unknownValueIsRestricted(@TempDir final Path existHomeDir) throws Exception {
        final Configuration configuration = configuration(existHomeDir, "submission=\"everyone\"", "", "");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }
}
