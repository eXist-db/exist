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
package org.exist.xquery;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.functions.math.MathModule;
import org.exist.xquery.functions.util.UtilModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A location hint which names a Java class imports a module only if the administrator has enabled
 * that module. Otherwise disabling a module in conf.xml, or leaving it out, would take nothing away
 * from a user who knows the name of its class.
 */
public class JavaModuleImportTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String MATH_NS = MathModule.NAMESPACE_URI;

    private Class<?> disabled;

    @AfterEach
    void enableAgain() {
        if (disabled != null) {
            enabledModules().put(MATH_NS, disabled);
            disabled = null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Class<?>> enabledModules() {
        return (Map<String, Class<?>>) existEmbeddedServer.getBrokerPool().getConfiguration()
                .getProperty(XQueryContext.PROPERTY_BUILT_IN_MODULES);
    }

    /** What enabled="no" on a module in conf.xml does when the configuration is read. */
    private void disableMathModule() {
        disabled = enabledModules().remove(MATH_NS);
        assertThat(disabled).isEqualTo(MathModule.class);
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, query, null).getStringValue();
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static String importMathByClassName() {
        return "import module namespace m = '" + MATH_NS + "' at 'java:" + MathModule.class.getName() + "'; m:pi() > 3";
    }

    @Test
    void enabledModuleIsImportedByClassName() throws Exception {
        assertThat(query(guest(), importMathByClassName())).isEqualTo("true");
        assertThat(query(guest(), "import module namespace u = '" + UtilModule.NAMESPACE_URI + "' at 'java:"
                + UtilModule.class.getName() + "'; u:system-property('product-name')")).isNotEmpty();
    }

    @Test
    void disabledModuleIsNotImportedByClassName() {
        disableMathModule();
        for (final Subject subject : List.of(guest(), dba())) {
            assertThatThrownBy(() -> query(subject, importMathByClassName()))
                    .isInstanceOf(XPathException.class)
                    .hasMessageContaining("XQST0059")
                    .hasMessageContaining(MathModule.class.getName())
                    .hasMessageContaining("not enabled");
        }
    }

    @Test
    void disabledModuleIsNotImportedWithoutLocation() {
        disableMathModule();
        assertThatThrownBy(() -> query(guest(), "import module namespace m = '" + MATH_NS + "'; m:pi() > 3"))
                .isInstanceOf(XPathException.class);
    }

    @Test
    void classWhichNoConfigurationNamesIsNotImported() {
        // on the class path of the tests, registered nowhere
        assertThatThrownBy(() -> query(guest(), "import module namespace t = 'http://exist-db.org/test' at 'java:"
                + TestModule.class.getName() + "'; t:test()"))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("XQST0059")
                .hasMessageContaining("not enabled");
    }

    @Test
    void classWhichIsNoModuleIsNotLoaded() {
        assertThatThrownBy(() -> query(guest(), "import module namespace x = 'urn:x' at 'java:java.lang.Runtime'; 1"))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not enabled");
    }
}
