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
package org.exist.security.internal;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.exist.security.EXistSchemaType;
import org.exist.security.ExternalAccess;
import org.exist.security.Group;
import org.exist.security.SecurityManager;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At startup the members of the group named by network-access-group are logged: at INFO for the group the
 * database created for the setting, at WARN for a group of that name which was there for another purpose.
 */
public class NetworkAccessGroupStartupTest {

    private static final String REALM_LOGGER = RealmImpl.class.getName();

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private CapturingAppender appender;

    @BeforeEach
    void attachAppender() {
        appender = new CapturingAppender();
        appender.start();
        // the test log4j2 config sets the root logger to OFF, so install a logger config of our own
        final LoggerContext ctx = ((Logger) LogManager.getLogger(REALM_LOGGER)).getContext();
        final Configuration config = ctx.getConfiguration();
        config.addAppender(appender);
        final LoggerConfig loggerConfig = new LoggerConfig(REALM_LOGGER, Level.ALL, false);
        loggerConfig.addAppender(appender, Level.ALL, null);
        config.addLogger(REALM_LOGGER, loggerConfig);
        ctx.updateLoggers();
    }

    @AfterEach
    void detachAppender() {
        final LoggerContext ctx = ((Logger) LogManager.getLogger(REALM_LOGGER)).getContext();
        ctx.getConfiguration().removeLogger(REALM_LOGGER);
        ctx.updateLoggers();
        appender.stop();
    }

    @Test
    void membersAreLoggedAndAGroupNotCreatedForTheSettingIsWarnedAbout() throws Exception {
        final String group = ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP;

        existEmbeddedServer.restart();
        assertThat(messages(Level.INFO)).anySatisfy(m -> assertThat(m).contains("'" + group + "'").endsWith(": none"));
        assertThat(messages(Level.WARN)).noneMatch(m -> m.contains("network-access-group"));

        query("sm:create-account('net-member', 'a-password', '" + group + "', ())");
        appender.events.clear();
        existEmbeddedServer.restart();
        assertThat(messages(Level.INFO)).anySatisfy(m -> assertThat(m).contains("'" + group + "'").contains("net-member"));
        assertThat(messages(Level.WARN)).noneMatch(m -> m.contains("network-access-group"));

        // the same name, but a group the installation keeps for something else
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final SecurityManager sm = pool.getSecurityManager();
        try (final DBBroker broker = pool.get(Optional.of(sm.getSystemSubject()))) {
            final Group existing = sm.getGroup(group);
            existing.setMetadataValue(EXistSchemaType.DESCRIPTION, "Editors of the newsletter");
            sm.updateGroup(existing);
        }
        appender.events.clear();
        existEmbeddedServer.restart();
        assertThat(messages(Level.WARN)).anySatisfy(m -> assertThat(m)
                .contains("'" + group + "'").contains("was not created for it").contains("net-member"));
    }

    private List<String> messages(final Level level) {
        final List<String> messages = new ArrayList<>();
        for (final LogEvent event : appender.events) {
            if (event.getLevel() == level) {
                messages.add(event.getMessage().getFormattedMessage());
            }
        }
        return messages;
    }

    private static void query(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            pool.getXQueryService().execute(broker, query, null);
        }
    }

    private static final class CapturingAppender extends AbstractAppender {
        private final List<LogEvent> events = new ArrayList<>();

        CapturingAppender() {
            super("network-access-group-capture", null, null, false, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(final LogEvent event) {
            events.add(event.toImmutable());
        }
    }
}
