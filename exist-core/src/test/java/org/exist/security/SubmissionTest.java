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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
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

public class SubmissionTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private static Subject subject(final String name, final int id, final boolean authenticated) {
        final Subject subject = createNiceMock(Subject.class);
        expect(subject.getName()).andReturn(name).anyTimes();
        expect(subject.getId()).andReturn(id).anyTimes();
        expect(subject.isAuthenticated()).andReturn(authenticated).anyTimes();
        replay(subject);
        return subject;
    }

    @Test
    public void whoMaySubmit() {
        // submission, user, guest, not logged in
        final Object[][] cases = {
                { Submission.DISABLED, false, false, false },
                { Submission.ENABLED, true, true, true },
                { Submission.AUTHENTICATED, true, false, false },
        };
        for (final Object[] c : cases) {
            final Submission submission = (Submission) c[0];
            assertThat(submission.isAllowed(subject("user", 42, true))).as(submission + " user").isEqualTo(c[1]);
            assertThat(submission.isAllowed(subject("guest", RealmImpl.GUEST_ACCOUNT_ID, true))).as(submission + " guest").isEqualTo(c[2]);
            assertThat(submission.isAllowed(subject("user", 42, false))).as(submission + " not logged in").isEqualTo(c[3]);
            assertThat(submission.isAllowed(null)).as(submission + " nobody").isEqualTo(submission == Submission.ENABLED);
        }
    }

    @Test
    public void adminIsNotGuest() {
        // the id of the guest group is that of the admin account: it must not be mistaken for guest
        assertThat(Submission.AUTHENTICATED.isAllowed(subject("admin", RealmImpl.ADMIN_ACCOUNT_ID, true))).isTrue();
    }

    @Test
    public void check() {
        assertThatCode(() -> Submission.AUTHENTICATED.check(subject("user", 42, true), "XQuery")).doesNotThrowAnyException();
        assertThatThrownBy(() -> Submission.AUTHENTICATED.check(subject("guest", RealmImpl.GUEST_ACCOUNT_ID, true), "XQuery"))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessage("User 'guest' is not allowed to submit XQuery for execution");
    }

    @Test
    public void parse() {
        assertThat(Submission.parse("disabled")).isEqualTo(Submission.DISABLED);
        assertThat(Submission.parse("enabled")).isEqualTo(Submission.ENABLED);
        assertThat(Submission.parse(" Authenticated ")).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.parse("everyone")).isNull();
        assertThat(Submission.parse(null)).isNull();
    }

    @Test
    public void restrictedWithoutConfiguration() {
        assertThat(Submission.xquery(null)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xupdate(null)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xsl(null)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    public void aServletCanOnlyRestrict() {
        // database, servlet, expected
        final Submission[][] cases = {
                { Submission.ENABLED, Submission.ENABLED, Submission.ENABLED },
                { Submission.ENABLED, Submission.AUTHENTICATED, Submission.AUTHENTICATED },
                { Submission.ENABLED, Submission.DISABLED, Submission.DISABLED },
                { Submission.AUTHENTICATED, Submission.ENABLED, Submission.AUTHENTICATED },
                { Submission.AUTHENTICATED, Submission.AUTHENTICATED, Submission.AUTHENTICATED },
                { Submission.AUTHENTICATED, Submission.DISABLED, Submission.DISABLED },
                { Submission.DISABLED, Submission.ENABLED, Submission.DISABLED },
                { Submission.DISABLED, Submission.AUTHENTICATED, Submission.DISABLED },
                { Submission.DISABLED, Submission.DISABLED, Submission.DISABLED },
        };
        for (final Submission[] c : cases) {
            assertThat(c[0].restrictedBy(c[1])).as("database " + c[0] + ", servlet " + c[1]).isEqualTo(c[2]);
        }
    }

    @Test
    public void aServletWithoutASettingFollowsTheDatabase() {
        for (final Submission database : Submission.values()) {
            assertThat(database.restrictedBy(null)).isEqualTo(database);
        }
    }

    @Test
    public void forAServlet() {
        assertThat(FeatureEnabled.of(Submission.DISABLED)).isEqualTo(FeatureEnabled.FALSE);
        assertThat(FeatureEnabled.of(Submission.ENABLED)).isEqualTo(FeatureEnabled.TRUE);
        assertThat(FeatureEnabled.of(Submission.AUTHENTICATED)).isEqualTo(FeatureEnabled.AUTHENTICATED_USERS_ONLY);
    }

    /**
     * The conf.xml of the tests, with every submission attribute replaced.
     */
    private Configuration configuration(final String xquery, final String xupdate) throws Exception {
        return configuration(xquery, xupdate, "");
    }

    private Configuration configuration(final String xquery, final String xupdate, final String transformer) throws Exception {
        final Path existHomeDir = temporaryFolder.getRoot().toPath();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = SubmissionTest.class.getResourceAsStream("/conf.xml")) {
            final byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                bytes.write(buffer, 0, read);
            }
        }
        final String canonical = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        final String conf = canonical
                .replaceAll("\\ssubmission=\"[^\"]*\"", "")
                .replaceFirst("<xquery ", "<xquery " + xquery + " ")
                .replaceFirst("<xupdate ", "<xupdate " + xupdate + " ")
                // the element itself, not the example in the comment before it
                .replaceFirst("(?m)^(\\s{1,4})<transformer ", "$1<transformer " + transformer + " ");
        final Path file = existHomeDir.resolve("test-conf.xml");
        Files.write(file, conf.getBytes(StandardCharsets.UTF_8));
        return new Configuration(file.toString(), Optional.of(existHomeDir));
    }

    @Test
    public void restrictedUnlessConfigured() throws Exception {
        final Configuration configuration = configuration("", "");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xupdate(configuration)).isEqualTo(Submission.AUTHENTICATED);
        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    public void configuredForEachOnItsOwn() throws Exception {
        final Configuration configuration = configuration("submission=\"enabled\"", "submission=\"disabled\"");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.ENABLED);
        assertThat(Submission.xupdate(configuration)).isEqualTo(Submission.DISABLED);
        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    public void stylesheetConfiguredOnItsOwn() throws Exception {
        final Configuration configuration = configuration("", "", "submission=\"enabled\"");

        assertThat(Submission.xsl(configuration)).isEqualTo(Submission.ENABLED);
        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }

    @Test
    public void unknownValueIsRestricted() throws Exception {
        final Configuration configuration = configuration("submission=\"everyone\"", "");

        assertThat(Submission.xquery(configuration)).isEqualTo(Submission.AUTHENTICATED);
    }
}
