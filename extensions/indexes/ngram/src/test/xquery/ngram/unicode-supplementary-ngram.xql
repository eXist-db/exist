(:
 : eXist-db Open Source Native XML Database
 : Copyright (C) 2001 The eXist-db Authors
 :
 : info@exist-db.org
 : http://www.exist-db.org
 :
 : This library is free software; you can redistribute it and/or
 : modify it under the terms of the GNU Lesser General Public
 : License as published by the Free Software Foundation; either
 : version 2.1 of the License, or (at your option) any later version.
 :
 : This library is distributed in the hope that it will be useful,
 : but WITHOUT ANY WARRANTY; without even the implied warranty of
 : MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 : Lesser General Public License for more details.
 :
 : You should have received a copy of the GNU Lesser General Public
 : License along with this library; if not, write to the Free Software
 : Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 :)
xquery version "3.1";
(:~
 : XQsuite tests for ngram index handling of Supplementary Multilingual Plane (SMP)
 : and Supplementary Ideographic Plane (SIP) characters.
 :
 : Verifies that ngram:contains finds all 20 SMP/SIP code points from issue #787,
 : and that ngram:wildcard-contains(., '.') matches one supplementary character (no chopping).
 :
 : @see https://github.com/eXist-db/exist/issues/787
 : @see https://www.unicode.org/roadmaps/smp/
 :)

module namespace unic-smp-n="http://exist-db.org/xquery/ngram/test/unic-smp-supplementary";

declare namespace test="http://exist-db.org/xquery/xqsuite";

(:~
 : All 20 SMP/SIP code points from issue #787, grouped as in the issue report.
 : @return map with keys smp-indexed, smp-dropped, sip-indexed, sip-dropped; values are sequences of xs:integer codepoints
 :)
declare variable $unic-smp-n:CODEPOINTS := map {
    "smp-indexed": (65536, 66321, 66661, 68200, 68608),
    "smp-dropped": (65797, 65930, 128336, 128512, 119558, 128267),
    "sip-indexed": (131072, 131369, 145429, 170811, 178084),
    "sip-dropped": (183618, 178231, 178671, 183785)
};

(:~
 : Flattened sequence of all codepoints in issue order (smp-indexed, smp-dropped, sip-indexed, sip-dropped).
 : @return xs:integer* all 20 codepoints
 :)
declare variable $unic-smp-n:ALL_CODEPOINTS := (
    $unic-smp-n:CODEPOINTS("smp-indexed"),
    $unic-smp-n:CODEPOINTS("smp-dropped"),
    $unic-smp-n:CODEPOINTS("sip-indexed"),
    $unic-smp-n:CODEPOINTS("sip-dropped")
);

(:~
 : Map from codepoint (xs:integer) to group name for informative test output and document attributes.
 : @return map(xs:integer, xs:string) codepoint to "smp-indexed" | "smp-dropped" | "sip-indexed" | "sip-dropped"
 :)
declare variable $unic-smp-n:CP_TO_GROUP := map:merge(
    for $k in map:keys($unic-smp-n:CODEPOINTS)
    return for $cp in $unic-smp-n:CODEPOINTS($k) return map:entry($cp, $k)
);

(:~
 : Test document: one p per supplementary codepoint (with @group), plus p elements for character-class
 : tests and w elements for wildcard tests (a lone SMP character, a lone SIP character, and two with a
 : supplementary character adjacent to literal ASCII text, one on either side).
 : @return document-node() root with 20 codepoint-coverage p elements, 4 character-class p elements, and 4 w elements
 :)
declare variable $unic-smp-n:XML as document-node() := document {
    <root>{
        for $cp in $unic-smp-n:ALL_CODEPOINTS
        return <p group="{ $unic-smp-n:CP_TO_GROUP($cp) }">{ codepoints-to-string($cp) }</p>,
        <p id="wildcard-class-smp">{"x" || codepoints-to-string(119096) || "y"}</p>,
        <p id="wildcard-class-smp-twice">{"x" || codepoints-to-string(119096) || codepoints-to-string(119096) || "y"}</p>,
        <p id="wildcard-class-a">xay</p>,
        <p id="wildcard-class-z">xzy</p>,
        <w which="smp">{ codepoints-to-string($unic-smp-n:CODEPOINTS("smp-dropped")[4]) }</w>,
        <w which="sip">{ codepoints-to-string($unic-smp-n:CODEPOINTS("sip-dropped")[1]) }</w>,
        <w which="mixed">{ "ab" || codepoints-to-string($unic-smp-n:CODEPOINTS("smp-dropped")[4]) }</w>,
        <w which="mixed-prefix">{ codepoints-to-string($unic-smp-n:CODEPOINTS("smp-dropped")[4]) || "ab" }</w>
    }</root>
};

(:~
 : Collection configuration with ngram index on elements p and w.
 : @return element(collection) eXist collection config
 :)
declare variable $unic-smp-n:xconf :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index>
            <ngram qname="p"/>
            <ngram qname="w"/>
        </index>
    </collection>;

(:~ Name of the test collection (no path). :)
declare variable $unic-smp-n:COLLECTION_NAME := "unicode-supplementary-ngram";

(:~ Full path of the test collection. :)
declare variable $unic-smp-n:COLLECTION := "/db/" || $unic-smp-n:COLLECTION_NAME;

(:~
 : XQsuite setUp: create test and config collections, store document and xconf, reindex.
 :)
declare
    %test:setUp
function unic-smp-n:setup() {
    ( xmldb:create-collection("/db/system", "config"),
      xmldb:create-collection("/db/system/config", "db"),
      xmldb:create-collection("/db", $unic-smp-n:COLLECTION_NAME),
      xmldb:create-collection("/db/system/config/db", $unic-smp-n:COLLECTION_NAME),
      xmldb:store($unic-smp-n:COLLECTION, "test.xml", $unic-smp-n:XML),
      xmldb:store("/db/system/config/db/" || $unic-smp-n:COLLECTION_NAME, "collection.xconf", $unic-smp-n:xconf),
      xmldb:reindex($unic-smp-n:COLLECTION) )
};

(:~
 : XQsuite tearDown: remove test collection and its config collection.
 :)
declare
    %test:tearDown
function unic-smp-n:tearDown() {
    xmldb:remove($unic-smp-n:COLLECTION),
    xmldb:remove("/db/system/config/db/" || $unic-smp-n:COLLECTION_NAME)
};

(:~
 : Counts how many codepoints in the given group ngram:contains finds.
 :
 : @param $group group name: smp-indexed | smp-dropped | sip-indexed | sip-dropped
 : @return xs:string "group: count" e.g. "smp-indexed: 5"
 :)
declare function unic-smp-n:ngram-contains-count($group as xs:string) as xs:string {
    let $codepoints := $unic-smp-n:CODEPOINTS($group),
        $found := sum(
            for $cp in $codepoints
            return if (count(collection($unic-smp-n:COLLECTION)//p[ngram:contains(., codepoints-to-string($cp))]) gt 0)
                   then 1 else 0
        )
    return $group || ": " || $found
};

(:~
 : Asserts that ngram:contains finds all supplementary characters in group smp-indexed (5 codepoints).
 : @return xs:string "smp-indexed: 5"
 :)
declare
    %test:assertEquals("smp-indexed: 5")
function unic-smp-n:ngram-contains-supplementary-smp-indexed() {
    unic-smp-n:ngram-contains-count("smp-indexed")
};

(:~
 : Asserts that ngram:contains finds all supplementary characters in group smp-dropped (6 codepoints).
 : @return xs:string "smp-dropped: 6"
 :)
declare
    %test:assertEquals("smp-dropped: 6")
function unic-smp-n:ngram-contains-supplementary-smp-dropped() {
    unic-smp-n:ngram-contains-count("smp-dropped")
};

(:~
 : Asserts that ngram:contains finds all supplementary characters in group sip-indexed (5 codepoints).
 : @return xs:string "sip-indexed: 5"
 :)
declare
    %test:assertEquals("sip-indexed: 5")
function unic-smp-n:ngram-contains-supplementary-sip-indexed() {
    unic-smp-n:ngram-contains-count("sip-indexed")
};

(:~
 : Asserts that ngram:contains finds all supplementary characters in group sip-dropped (4 codepoints).
 : No longer reproduces (verified 2026-09-24).
 :
 : @return xs:string "sip-dropped: 4"
 : @see https://github.com/eXist-db/exist/issues/787
 :)
declare
    %test:assertEquals("sip-dropped: 4")
function unic-smp-n:ngram-contains-supplementary-sip-dropped() {
    unic-smp-n:ngram-contains-count("sip-dropped")
};

(:~
 : Asserts that ngram:wildcard-contains(., '.') matches the single w with SMP character (U+1F600).
 : Uses the main test document (w elements).
 :
 : @return xs:integer 1 if one match
 : @see https://github.com/eXist-db/exist/issues/787
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-one-dot-smp() {
    count(collection($unic-smp-n:COLLECTION)//w[@which eq "smp"][ngram:wildcard-contains(., '.')])
};

(:~
 : Asserts that ngram:wildcard-contains(., '.') matches the single w with SIP character (U+2CD02).
 : Uses the main test document (w elements).
 :
 : @return xs:integer 1 if one match
 : @see https://github.com/eXist-db/exist/issues/787
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-one-dot-sip() {
    count(collection($unic-smp-n:COLLECTION)//w[@which eq "sip"][ngram:wildcard-contains(., '.')])
};

(:~
 : Asserts that a supplementary codepoint inside a wildcard character class is treated as one
 : alternative, so the query matches the supplementary character and the ASCII alternative only.
 : Regression test for issue #7090.
 :
 : @return xs:string comma-separated IDs of the matching elements
 :)
declare
    %test:assertEquals("wildcard-class-a,wildcard-class-smp")
function unic-smp-n:ngram-wildcard-supplementary-character-class() {
    let $pattern := "x[a" || codepoints-to-string(119096) || "]y"
    return string-join(
        for $p in collection($unic-smp-n:COLLECTION)//p[ngram:wildcard-contains(., $pattern)]
        order by string($p/@id)
        return string($p/@id),
        ","
    )
};

(:~
 : Asserts that a character class containing only a supplementary codepoint matches that one character.
 : @return xs:string comma-separated IDs of the matching elements
 :)
declare
    %test:assertEquals("wildcard-class-smp")
function unic-smp-n:ngram-wildcard-supplementary-only-class() {
    let $pattern := "x[" || codepoints-to-string(119096) || "]y"
    return string-join(
        for $p in collection($unic-smp-n:COLLECTION)//p[ngram:wildcard-contains(., $pattern)]
        order by string($p/@id)
        return string($p/@id),
        ","
    )
};

(:~
 : Asserts that ngram:wildcard-contains(., '^ab.$') matches "ab" followed by one supplementary
 : character. Regression test for a mixed literal+wildcard match being chopped mid-surrogate-pair:
 : the trailing wildcard's length constraint was expanded in UTF-16 code units rather than Unicode
 : codepoints, so a single supplementary character (2 UTF-16 units) never satisfied a single-character
 : ('.') wildcard, and the end-anchor check then rejected the match entirely.
 :
 : @return xs:integer 1 if one match
 : @see https://github.com/eXist-db/exist/issues/787
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-mixed-literal-end-anchor() {
    count(collection($unic-smp-n:COLLECTION)//w[@which eq "mixed"][ngram:wildcard-contains(., '^ab.$')])
};

(:~
 : Asserts that ngram:wildcard-contains(., '^.ab$') matches one supplementary character followed by
 : "ab". Regression test for the backward-expansion counterpart of the bug above: a leading wildcard's
 : length constraint was expanded in UTF-16 code units rather than Unicode codepoints.
 :
 : @return xs:integer 1 if one match
 : @see https://github.com/eXist-db/exist/issues/787
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-mixed-literal-start-anchor() {
    count(collection($unic-smp-n:COLLECTION)//w[@which eq "mixed-prefix"][ngram:wildcard-contains(., '^.ab$')])
};

(:~
 : Asserts that a wildcard-only pattern in a step's only predicate, which is pre-selected, finds the two w
 : made up of one supplementary character.
 :
 : @return xs:integer 2
 :)
declare
    %test:assertEquals(2)
function unic-smp-n:ngram-wildcard-only-pre-selected() {
    count(collection($unic-smp-n:COLLECTION)//w[ngram:wildcard-contains(., '^.$')])
};

(:~
 : Asserts that a wildcard-only pattern outside a predicate finds the same two w.
 :
 : @return xs:integer 2
 :)
declare
    %test:assertEquals(2)
function unic-smp-n:ngram-wildcard-only-direct() {
    count(ngram:wildcard-contains(collection($unic-smp-n:COLLECTION)//w, '^.$'))
};

(:~
 : Asserts that a wildcard-only pattern on a child path measures the indexed w, not the root it is in,
 : and does not look at the p elements, which are indexed too.
 :
 : @return xs:integer 1
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-only-on-a-child() {
    count(collection($unic-smp-n:COLLECTION)/root[ngram:wildcard-contains(w, '^.$')])
};

(:~
 : Asserts that a mixed literal and wildcard pattern on a child path expands and anchors the match
 : within the indexed w, not the root it is in.
 :
 : @return xs:integer 1
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-mixed-on-a-child() {
    count(collection($unic-smp-n:COLLECTION)/root[ngram:wildcard-contains(w, '^ab.$')])
};

(:~
 : Asserts that the match of a wildcard-only pattern highlights the whole supplementary character.
 :
 : @return xs:string the character
 :)
declare
    %test:assertEquals("&#x1F600;")
function unic-smp-n:ngram-wildcard-only-highlight() {
    let $w := collection($unic-smp-n:COLLECTION)//w[@which eq "smp"][ngram:wildcard-contains(., '^.$')]
    return string(util:expand($w)//exist:match)
};

(:~
 : Asserts that a wildcard-only pattern on an element that only contains indexed nodes measures those
 : nodes, not the element: root's own value is far longer than one character. The element is passed in a
 : variable, as for a step (even '.') the step's own qname is the one looked up in the index.
 :
 : @return xs:integer 1
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-only-on-an-ancestor() {
    let $root := collection($unic-smp-n:COLLECTION)/root
    return count(ngram:wildcard-contains($root, '^.$'))
};

(:~
 : Asserts that a mixed literal and wildcard pattern on an element that only contains indexed nodes
 : expands and anchors the match within the indexed w, not the element, passed in a variable as above.
 :
 : @return xs:integer 1
 :)
declare
    %test:assertEquals(1)
function unic-smp-n:ngram-wildcard-mixed-on-an-ancestor() {
    let $root := collection($unic-smp-n:COLLECTION)/root
    return count(ngram:wildcard-contains($root, '^ab.$'))
};
