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

import org.exist.EXistException;
import org.exist.security.internal.aider.UserAider;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An account created disabled - as a package's non-login owner account is - must round-trip
 * through {@code addAccount} as disabled, and must then be refused at authentication while
 * still existing as a usable resource owner.
 *
 * This is what makes a non-login application account (see
 * {@link org.exist.repo.Deployment#checkUserSettings}) actually prevent a login: the aider's
 * {@code enabled=false} is carried into the stored account, and the realm rejects a disabled
 * account regardless of the password presented.
 */
public class DisabledAccountTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String OWNER = "app-owner-acct";
    private static final String PASSWORD = "the-random-one";

    @BeforeAll
    static void createDisabledOwner() throws EXistException, PermissionDeniedException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final SecurityManager sm = pool.getSecurityManager();
        try (final DBBroker broker = pool.get(Optional.of(sm.getSystemSubject()))) {
            final UserAider aider = new UserAider(OWNER);
            aider.setPassword(PASSWORD);
            aider.setEnabled(false);
            sm.addAccount(broker, aider);
        }
    }

    @Test
    public void disabledFlagSurvivesAccountCreation() {
        final SecurityManager sm = existEmbeddedServer.getBrokerPool().getSecurityManager();

        assertTrue(sm.hasAccount(OWNER), "the owner account is created");
        assertFalse(sm.getAccount(OWNER).isEnabled(),
                "the account is stored disabled - the aider's enabled=false must be carried over");
    }

    @Test
    public void disabledAccountCannotAuthenticate() {
        final SecurityManager sm = existEmbeddedServer.getBrokerPool().getSecurityManager();

        // even with the correct password, a disabled account is refused
        assertThrows(AuthenticationException.class, () -> sm.authenticate(OWNER, PASSWORD),
                "a disabled account must not authenticate, even with the right password");
    }
}
