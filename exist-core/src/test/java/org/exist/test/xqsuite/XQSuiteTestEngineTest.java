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
package org.exist.test.xqsuite;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.reporting.ReportEntry;
import org.junit.platform.engine.support.descriptor.FilePosition;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.testkit.engine.EngineExecutionResults;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.Event;
import org.opentest4j.AssertionFailedError;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class XQSuiteTestEngineTest {

    private static final String FIXTURES = "src/test/resources/org/exist/test/runner/";

    /** the line of "function single:f1()" in single-test.xqm */
    private static final int SINGLE_TEST_FUNCTION_LINE = 30;

    @XQSuite(value = FIXTURES + "single-test.xqm", fixture = true)
    static class SingleTest {
    }

    @XQSuite(value = FIXTURES + "failing-assertion.xqm", fixture = true)
    static class FailingAssertion {
    }

    @XQSuite(value = FIXTURES + "failing-both.xqm", fixture = true)
    static class FailingBoth {
    }

    @XQSuite(value = FIXTURES + "failing-serialization.xqm", fixture = true)
    static class FailingSerialization {
    }

    @XQSuite(value = FIXTURES + "failing-boolean.xqm", fixture = true)
    static class FailingBoolean {
    }

    @XQSuite(value = FIXTURES + "no-tests.xqm", fixture = true)
    static class NoTests {
    }

    @XQSuite(value = FIXTURES + "hyphenated-prefix.xqm", fixture = true)
    static class HyphenatedPrefix {
    }

    @XQSuite(value = "src/test/resources/does/not/exist.xqm", fixture = true)
    static class MissingFile {
    }

    @XQSuite(value = FIXTURES + "failing-assertion.xqm", knownFailures = FIXTURES + "known-failures.lst", fixture = true)
    static class KnownFailure {
    }

    @XQSuite(value = FIXTURES + "single-test.xqm", knownFailures = FIXTURES + "known-failures-stale.lst", fixture = true)
    static class StaleKnownFailure {
    }

    @XQSuite(value = FIXTURES + "statistics-test.xqm", fixture = true)
    static class Statistics {
    }

    @XQSuite(value = FIXTURES + "statistics-test.xqm", properties = "xquery.enable-query-rewriting=no", fixture = true)
    static class StatisticsWithoutOptimizer {
    }

    @XQSuite(value = FIXTURES + "statistics-test.xqm", properties = "xquery.enable-query-rewriting=no",
            knownFailures = FIXTURES + "known-failures-statistics.lst", fixture = true)
    static class ListedStatisticsWithoutOptimizer {
    }

    @XQSuite(value = FIXTURES + "only-statistics.xqm", properties = "xquery.enable-query-rewriting=no", fixture = true)
    static class OnlyStatisticsWithoutOptimizer {
    }

    @XQSuite(value = FIXTURES + "single-test.xqm", properties = "no-separator", fixture = true)
    static class MalformedProperty {
    }

    @XQSuite(value = FIXTURES + "keyword-prefix.xqm", fixture = true)
    static class KeywordPrefix {
    }

    @XQSuite(value = FIXTURES + "global-trace.xqm", parallel = true, fixture = true)
    static class GlobalTraceParallel {
    }

    @XQSuite(value = FIXTURES + "global-trace.xqm", fixture = true)
    static class GlobalTraceSerial {
    }

    /** a file without tests, then a file with one */
    @XQSuite(value = FIXTURES + "one-bad-file", fixture = true)
    static class OneBadFile {
    }

    private static EngineExecutionResults run(final Class<?> suite) {
        return EngineTestKit.engine(XQSuiteTestEngine.ENGINE_ID).selectors(selectClass(suite))
                .configurationParameter(XQSuiteSettings.FIXTURES, "true").execute();
    }

    private static List<Throwable> failures(final EngineExecutionResults results) {
        return results.testEvents().failed().list().stream()
                .map(event -> event.getRequiredPayload(TestExecutionResult.class).getThrowable().orElseThrow())
                .toList();
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void passingTestIsReportedAsSucceeded() {
        run(SingleTest.class).testEvents().assertStatistics(stats -> stats.started(1).succeeded(1).failed(0).skipped(0));
    }

    @Test
    void failingAssertionIsReportedWithExpectedAndActual() {
        final EngineExecutionResults results = run(FailingAssertion.class);
        results.testEvents().assertStatistics(stats -> stats.started(1).failed(1));

        final Throwable failure = failures(results).get(0);
        final AssertionFailedError assertionFailure = assertInstanceOf(AssertionFailedError.class, failure);
        assertEquals("expected", assertionFailure.getExpected().getValue(), "the expected value should not carry the assertion message");
        assertEquals("actual", assertionFailure.getActual().getValue());
    }

    @Test
    void failureMessageCarriesExpectedAndActual() {
        // surefire keeps the message and drops the separate expected and actual values, so without this
        // a failed assertion in a report cannot be told apart from an empty result
        final String message = assertInstanceOf(AssertionFailedError.class, failures(run(FailingAssertion.class)).get(0)).getMessage();
        assertTrue(message.startsWith("XQuery failure: failing-assertion.xqm:"), message);
        assertTrue(message.contains(": assertEquals failed"), message);
        assertFalse(message.contains("==>"), message);
        assertTrue(message.endsWith(System.lineSeparator() + "expected: <expected> but was: <actual>"), message);
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void assertionFailureAndUnexpectedErrorAreBothReported() {
        run(FailingBoth.class).testEvents().assertStatistics(stats -> stats.started(2).failed(2));
    }

    @Test
    void nodeResultIsNotEscapedIntoTheFailureMessage() {
        final AssertionFailedError failure = assertInstanceOf(AssertionFailedError.class, failures(run(FailingSerialization.class)).get(0));
        assertEquals("""
                <doc a="1">text</doc>""", failure.getActual().getValue(),
                "a node-valued result should reach the failure message as markup, not XML-escaped");
    }

    @Test
    void booleanAssertionReportsTheExpectedBoolean() {
        final List<AssertionFailedError> booleanFailures = failures(run(FailingBoolean.class)).stream()
                .map(failure -> assertInstanceOf(AssertionFailedError.class, failure))
                .toList();
        assertEquals(2, booleanFailures.size());
        for (final AssertionFailedError failure : booleanFailures) {
            final String expected = failure.getMessage().contains("notTrue") ? "true" : "false";
            assertEquals(expected, failure.getExpected().getValue(), failure.getMessage());
        }
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void testsAreReportedUnderTheNamesTheyWereDiscoveredWith() {
        // if discovery and the XQSuite runtime disagreed on a name, a test would be reported twice:
        // once as passed under the runtime's name and once as failed because it was never reported
        run(HyphenatedPrefix.class).testEvents().assertStatistics(stats -> stats.started(2).succeeded(2).failed(0));
    }

    @Test
    void assertionFailureLeadsToTheXQueryTestFile() {
        final Throwable failure = failures(run(FailingBoth.class)).stream()
                .filter(AssertionFailedError.class::isInstance)
                .findFirst()
                .orElseThrow();

        final boolean inStackTrace = java.util.Arrays.stream(failure.getStackTrace())
                .anyMatch(e -> e.getFileName() != null && e.getFileName().contains("failing-both"));
        final boolean inMessage = failure.getMessage() != null && failure.getMessage().contains("failing-both");
        assertTrue(inStackTrace || inMessage, "the failure should name the XQuery test file so an IDE can navigate to it");
    }

    @Test
    void assertionFailureStackFrameNamesTheTest() {
        final StackTraceElement frame = failures(run(FailingAssertion.class)).get(0).getStackTrace()[0];
        assertTrue(frame.getMethodName().endsWith("assertionFails"), frame.toString());
        assertFalse(frame.getClassName().isBlank(), frame.toString());
    }

    @Test
    void unexpectedErrorLeadsToTheJavaCode() {
        final Throwable failure = failures(run(FailingBoth.class)).stream()
                .filter(org.exist.xquery.XPathException.class::isInstance)
                .findFirst()
                .orElseThrow();

        assertTrue(java.util.Arrays.stream(failure.getStackTrace()).anyMatch(e -> e.getClassName().startsWith("org.exist")),
                "the error should keep its Java stack trace so an IDE can navigate to the code");
    }

    /** the failure of the suite: a test event if the suite has no file to run, the suite's own event otherwise */
    private static Throwable suiteFailure(final EngineExecutionResults results) {
        final List<Event> failed = results.allEvents().failed().list().stream()
                .filter(event -> event.getTestDescriptor().getUniqueId().getLastSegment().getType().equals("suite"))
                .toList();
        assertEquals(1, failed.size());
        return failed.get(0).getRequiredPayload(TestExecutionResult.class).getThrowable().orElseThrow();
    }

    @Test
    void fileWithoutTestsFailsTheSuite() {
        // a file that the discovery finds no test in is a mistake (it did not compile, or its prefix confused the
        // discovery), not a file to skip: the run would look green with its tests missing
        final EngineExecutionResults results = run(NoTests.class);
        final String message = suiteFailure(results).getMessage();
        assertTrue(message.contains("no-tests.xqm") && message.contains("no tests"), message);
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void moduleWhosePrefixIsAKeywordRuns() {
        // a module whose prefix is an XQuery keyword is found by the discovery like any other
        run(KeywordPrefix.class).testEvents().assertStatistics(stats -> stats.started(1).succeeded(1));
    }

    @Test
    void fileWithoutTestsDoesNotHideTheOtherFiles() {
        final EngineExecutionResults results = run(OneBadFile.class);
        // the test of the second file runs and passes; the suite, which reports the first file, fails
        results.testEvents().assertStatistics(stats -> stats.succeeded(1));
        final String message = suiteFailure(results).getMessage();
        assertTrue(message.contains("a-no-tests.xqm"), message);
    }

    @Test
    void databaseTraceInAParallelSuiteFailsTheSuite() {
        final EngineExecutionResults results = run(GlobalTraceParallel.class);
        final String message = suiteFailure(results).getMessage();
        assertTrue(message.contains("global-trace.xqm") && message.contains("system:clear-trace")
                && message.contains("%test:stats"), message);
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void databaseTraceInASerialSuiteRuns() {
        run(GlobalTraceSerial.class).testEvents().assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));
    }

    @Test
    void reportNameOfATestLeadsWithItsFile() {
        // XML reports group tests under the suite class, so the file has to be in the name, or tests of
        // different files of one suite cannot be told apart
        final List<String> names = run(SingleTest.class).testEvents().started().list().stream()
                .map(event -> event.getTestDescriptor().getDisplayName())
                .toList();
        assertEquals(1, names.size());
        assertTrue(names.get(0).startsWith("single-test.xqm: "), names.get(0));
    }

    @Test
    void testSourceIsTheLineOfItsFunction() {
        // so that an IDE jumps to the test, not to the top of its file
        final var sources = run(SingleTest.class).testEvents().started().list().stream()
                .map(event -> event.getTestDescriptor().getSource().orElseThrow())
                .toList();
        assertEquals(1, sources.size());
        final FileSource source = assertInstanceOf(FileSource.class, sources.get(0));
        assertEquals(FilePosition.from(SINGLE_TEST_FUNCTION_LINE), source.getPosition().orElseThrow());
    }

    @Test
    void fileTimeIsReportedForEachFile() {
        final List<Event> entries = run(SingleTest.class).allEvents().reportingEntryPublished().list();
        assertEquals(1, entries.size());
        final String millis = entries.get(0).getRequiredPayload(ReportEntry.class).getKeyValuePairs().get("file-time-ms");
        assertTrue(Long.parseLong(millis) >= 0);
    }

    @Test
    void listedKnownFailureIsReportedAsAborted() {
        final EngineExecutionResults results = run(KnownFailure.class);
        results.testEvents().assertStatistics(stats -> stats.started(1).aborted(1).failed(0));
        results.containerEvents().assertStatistics(stats -> stats.failed(0));
        final String message = results.testEvents().aborted().list().get(0).getRequiredPayload(TestExecutionResult.class)
                .getThrowable().orElseThrow().getMessage();
        assertTrue(message.startsWith("Known failure, listed in " + FIXTURES + "known-failures.lst"), message);
        assertTrue(message.contains("assertEquals failed"), "the original failure should stay readable: " + message);
    }

    @Test
    void listedTestThatPassesFailsTheSuite() {
        final EngineExecutionResults results = run(StaleKnownFailure.class);
        results.testEvents().assertStatistics(stats -> stats.started(1).succeeded(1));
        final List<Event> failedSuites = results.containerEvents().failed().list();
        assertEquals(1, failedSuites.size());
        final String message = failedSuites.get(0).getRequiredPayload(TestExecutionResult.class).getThrowable().orElseThrow().getMessage();
        assertTrue(message.endsWith(System.lineSeparator() + "single-test.xqm: f1"), message);
    }

    /**
     * The fixture, how many tests start, and how many of them succeed, fail or are left out. A file of statistics tests
     * alone has tests, since the discovery finds them: without the optimizer they are left out and the file is not
     * reported as one without tests.
     */
    static Stream<Arguments> statisticsTestRuns() {
        return Stream.of(
                Arguments.of(Statistics.class, 3, 2, 1, 0),
                Arguments.of(StatisticsWithoutOptimizer.class, 3, 1, 0, 2),
                Arguments.of(OnlyStatisticsWithoutOptimizer.class, 2, 0, 0, 2));
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @ParameterizedTest(name = "{0}")
    @MethodSource("statisticsTestRuns")
    void statisticsTestsAreCheckedWithTheOptimizerAndLeftOutWithoutIt(final Class<?> fixture, final int started,
            final int succeeded, final int failed, final int aborted) {
        run(fixture).testEvents().assertStatistics(
                stats -> stats.started(started).succeeded(succeeded).failed(failed).aborted(aborted));
    }

    @Test
    void statisticsTestLeftOutWithoutTheOptimizerSaysWhy() {
        final EngineExecutionResults results = run(StatisticsWithoutOptimizer.class);
        final String message = results.testEvents().aborted().list().get(0).getRequiredPayload(TestExecutionResult.class)
                .getThrowable().orElseThrow().getMessage();
        assertTrue(message.contains("needs the optimizer"), message);
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertion is delegated to assertStatistics, which asserts internally
    @Test
    void listedStatisticsTestLeftOutIsNotStale() {
        run(ListedStatisticsWithoutOptimizer.class).containerEvents().assertStatistics(stats -> stats.failed(0));
    }

    @Test
    void malformedConfigurationPropertyFailsTheSuite() {
        final List<Event> failedSuites = run(MalformedProperty.class).containerEvents().failed().list();
        assertEquals(1, failedSuites.size());
        final Throwable failure = failedSuites.get(0).getRequiredPayload(TestExecutionResult.class).getThrowable().orElseThrow();
        assertInstanceOf(IllegalArgumentException.class, failure);
    }

    @Test
    void suiteThatCannotBeDiscoveredFailsInsteadOfDisappearing() {
        final EngineExecutionResults results = run(MissingFile.class);
        results.testEvents().assertStatistics(stats -> stats.started(1).failed(1));
        final List<Event> failed = results.testEvents().failed().list();
        assertEquals(1, failed.size());
    }
}
