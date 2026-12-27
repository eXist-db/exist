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
package org.exist.indexing;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Something that an index does not do as its configuration says: a definition it cannot read or cannot keep, one that
 * repeats another, or one it applies with something else than it names.
 *
 * @param severity whether something is lost, or only done twice
 * @param index the index, by a short name such as {@code range}
 * @param definition the definition concerned, as a reader of the configuration finds it
 * @param conflictsWith the definition that applies instead or that is repeated, or null
 * @param effect what the index does
 */
public record IndexConfigurationProblem(@NonNull Severity severity, @NonNull String index,
        @NonNull String definition, @Nullable String conflictsWith, @NonNull String effect) {

    /** How serious a problem is. */
    public enum Severity {
        /** A definition does not apply: nothing is indexed for it. */
        ERROR,
        /** A definition applies, but not as written: it repeats another, or entries are written with something else. */
        WARNING
    }
}
