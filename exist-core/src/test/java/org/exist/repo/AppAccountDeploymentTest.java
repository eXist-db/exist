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
package org.exist.repo;

import org.exist.EXistException;
import org.exist.security.AuthenticationException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.SecurityManager;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.expath.pkg.repo.PackageException;
import org.expath.pkg.repo.XarFileSource;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The account an application package asks for in the permissions element of its repo.xml owns the
 * application's resources. Unless the package ships a password, nobody can log in to it; and an
 * account which still has the password an earlier version of the package shipped, which anybody can
 * read, loses it when a version without one is deployed.
 */
public class AppAccountDeploymentTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void accountWithoutPasswordCannotLogIn() throws Exception {
        deploy("app-a", "1.0.0", null);

        assertThat(securityManager().hasAccount("app-a")).isTrue();
        assertThat(securityManager().getAccount("app-a").isEnabled()).isFalse();
        assertCannotLogIn("app-a", "app-a");
        assertCannotLogIn("app-a", "");
        assertThat(query("sm:get-permissions(xs:anyURI('/db/apps/app-a'))//@owner/string()")).isEqualTo("app-a");
    }

    @Test
    public void accountWithShippedPasswordCanLogIn() throws Exception {
        deploy("app-b", "1.0.0", "secret-b");

        assertThat(securityManager().getAccount("app-b").isEnabled()).isTrue();
        assertThat(securityManager().authenticate("app-b", "secret-b").getName()).isEqualTo("app-b");
    }

    @Test
    public void upgradeRetiresThePasswordAnEarlierVersionShipped() throws Exception {
        deploy("app-c", "1.0.0", "app-c");
        assertThat(securityManager().authenticate("app-c", "app-c").getName()).isEqualTo("app-c");

        deploy("app-c", "1.0.1", null);

        assertThat(securityManager().getAccount("app-c").isEnabled()).isFalse();
        assertCannotLogIn("app-c", "app-c");
        assertThat(query("sm:get-permissions(xs:anyURI('/db/apps/app-c'))//@owner/string()")).isEqualTo("app-c");
    }

    @Test
    public void upgradeKeepsThePasswordAnAdministratorSet() throws Exception {
        deploy("app-d", "1.0.0", "app-d");
        query("sm:passwd('app-d', 'chosen-by-admin')");

        deploy("app-d", "1.0.1", null);

        assertThat(securityManager().getAccount("app-d").isEnabled()).isTrue();
        assertThat(securityManager().authenticate("app-d", "chosen-by-admin").getName()).isEqualTo("app-d");
    }

    @Test
    public void installRetiresAnEmptyPassword() throws Exception {
        // what earlier versions created for a package without a password
        query("sm:create-account('app-f', '', ())");
        assertThat(securityManager().authenticate("app-f", "").getName()).isEqualTo("app-f");

        deploy("app-f", "1.0.0", null);

        assertThat(securityManager().getAccount("app-f").isEnabled()).isFalse();
        assertCannotLogIn("app-f", "");
    }

    @Test
    public void installRetiresTheAccountNameAsPasswordWhoeverSetIt() throws Exception {
        // an account made by hand: it gets the package's resources, so a guessable password must not stay
        query("sm:create-account('app-g', 'app-g', ())");

        deploy("app-g", "1.0.0", null);

        assertThat(securityManager().getAccount("app-g").isEnabled()).isFalse();
        assertCannotLogIn("app-g", "app-g");
    }

    @Test
    public void dbaAccountIsNeverTouched() throws Exception {
        query("sm:create-account('app-e', 'app-e', 'dba', ())");

        deploy("app-e", "1.0.0", null);

        assertThat(securityManager().getAccount("app-e").isEnabled()).isTrue();
        assertThat(securityManager().authenticate("app-e", "app-e").getName()).isEqualTo("app-e");
    }

    private static SecurityManager securityManager() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager();
    }

    private static void assertCannotLogIn(final String user, final String password) {
        assertThatThrownBy(() -> securityManager().authenticate(user, password))
                .isInstanceOf(AuthenticationException.class);
    }

    private static String query(final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            return pool.getXQueryService().execute(broker, query, null).getStringValue();
        }
    }

    private void deploy(final String abbrev, final String version, final String password)
            throws IOException, PackageException, EXistException {
        final String descriptor = String.format(
                "<package xmlns=\"http://expath.org/ns/pkg\" name=\"http://exist-db.org/apps/test/%s\"\n" +
                "    abbrev=\"%s\" version=\"%s\" spec=\"1.0\">\n" +
                "    <title>%s</title>\n" +
                "</package>", abbrev, abbrev, version, abbrev);
        final String repoDescriptor = String.format(
                "<meta xmlns=\"http://exist-db.org/xquery/repo\">\n" +
                "    <description>%s</description>\n" +
                "    <type>application</type>\n" +
                "    <target>%s</target>\n" +
                "    <permissions user=\"%s\" group=\"%s\" mode=\"rw-rw-r--\"%s/>\n" +
                "</meta>", abbrev, abbrev, abbrev, abbrev,
                password == null ? "" : " password=\"" + password + "\"");

        final Path xarFile = temporaryFolder.newFile(abbrev + "-" + version + ".xar").toPath();
        try (final ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(xarFile))) {
            zos.putNextEntry(new ZipEntry("expath-pkg.xml"));
            zos.write(descriptor.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("repo.xml"));
            zos.write(repoDescriptor.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("index.xml"));
            zos.write("<index/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {
            new Deployment().installAndDeploy(broker, transaction, new XarFileSource(xarFile), null);
            transaction.commit();
        }
    }
}
