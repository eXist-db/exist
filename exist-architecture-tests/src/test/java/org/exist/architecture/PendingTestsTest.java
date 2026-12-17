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
package org.exist.architecture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A pending XQSuite test says why in a way that can be checked later: its reason names an issue ({@code #123} or the
 * issue's URL). A difference that is meant to stay gets an issue as well, which says so.
 *
 * <p>The tests that did not when this rule came in are recorded in {@code pending-without-reason.txt}. A new one fails,
 * and so does a recorded one that has gone or now has a reason, so the record only shrinks. Run with
 * {@code -Dpending.refreeze=true} to write it, and give the reason in the pull request if it grows.</p>
 */
class PendingTestsTest {

    private static final Path RECORD = Path.of("src/test/resources/pending-without-reason.txt");

    private static final Pattern PENDING = Pattern.compile(
            "%test:pending\\b(?:\\s*\\(\\s*(\"(?:[^\"]|\"\")*\"|'(?:[^']|'')*')\\s*\\))?");
    private static final Pattern FUNCTION = Pattern.compile("\\bfunction\\s+([\\w.-]+:[\\w.-]+)\\s*\\(");
    private static final Pattern REASON = Pattern.compile("#\\d+|/issues/\\d+");

    @Test
    void pendingTestsNameAnIssue() throws IOException {
        final Set<String> found = withoutReason(Path.of("..").toRealPath());
        if (Boolean.getBoolean("pending.refreeze")) {
            write(found);
        }
        final Set<String> recorded = Files.readAllLines(RECORD).stream()
                .filter(PendingTestsTest::isEntry)
                .collect(Collectors.toCollection(TreeSet::new));

        assertEquals(Set.of(), minus(found, recorded), "pending without an issue in the reason");
        assertEquals(Set.of(), minus(recorded, found), "no longer pending without a reason: remove from " + RECORD);
    }

    /** An entry names a test file; the other lines of the record are its license header. */
    private static boolean isEntry(final String line) {
        return line.contains("/src/test/");
    }

    private static void write(final Set<String> entries) throws IOException {
        final List<String> lines = new ArrayList<>(Files.readAllLines(RECORD));
        lines.removeIf(PendingTestsTest::isEntry);
        lines.addAll(entries);
        Files.write(RECORD, lines);
    }

    private static Set<String> minus(final Set<String> from, final Set<String> what) {
        final Set<String> rest = new TreeSet<>(from);
        rest.removeAll(what);
        return rest;
    }

    private static Set<String> withoutReason(final Path root) throws IOException {
        final Set<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(PendingTestsTest::isXQueryTest)
                    .forEach(file -> collect(root.relativize(file).toString().replace('\\', '/'), file, found));
        }
        return found;
    }

    private static boolean isXQueryTest(final Path file) {
        final String path = file.toString().replace('\\', '/');
        return path.contains("/src/test/") && !path.contains("/target/")
                && (path.endsWith(".xql") || path.endsWith(".xqm") || path.endsWith(".xq"));
    }

    private static void collect(final String name, final Path file, final Set<String> found) {
        final String code;
        try {
            code = withoutComments(Files.readString(file, StandardCharsets.ISO_8859_1));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        final Matcher pending = PENDING.matcher(code);
        while (pending.find()) {
            final String reason = pending.group(1);
            if (reason == null || !REASON.matcher(reason).find()) {
                final Matcher function = FUNCTION.matcher(code);
                found.add(name + " " + (function.find(pending.end()) ? function.group(1) : "?"));
            }
        }
    }

    /** XQuery comments nest; a mark inside one is not a mark. */
    private static String withoutComments(final String source) {
        final StringBuilder code = new StringBuilder(source.length());
        int depth = 0;
        for (int i = 0; i < source.length(); i++) {
            if (source.startsWith("(:", i)) {
                depth++;
                i++;
            } else if (depth > 0 && source.startsWith(":)", i)) {
                depth--;
                i++;
            } else if (depth == 0) {
                code.append(source.charAt(i));
            }
        }
        return code.toString();
    }
}
