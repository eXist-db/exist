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
 : A comparison with a long sequence of keys, as a join gives one, is answered by the range index as it is without an
 : index: Lucene allows 1,024 clauses in a query, and a query with one clause per key went past it from 342 integer or
 : date keys and from 1,025 keys of any type (#7111). Each query runs over the same data in a collection without an
 : index, in one with range indexes and in one with range fields, and has to give the answer without the index; the
 : route tests check that the index answered.
 :)
module namespace mk="http://exist-db.org/xquery/range/many-keys/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $mk:COLLECTIONS := ("none", "range", "field");

declare variable $mk:RANGE :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="@mkn" type="xs:integer"/>
                <create qname="@mks" type="xs:string"/>
                <create qname="@mkd" type="xs:date"/>
                <create qname="@mkx" type="xs:double"/>
            </range>
        </index>
    </collection>;

declare variable $mk:FIELD :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="mkitem">
                    <field name="mkfn" match="@mkn" type="xs:integer"/>
                    <field name="mkfs" match="@mks" type="xs:string"/>
                </create>
            </range>
        </index>
    </collection>;

(: 1,500 items with a value each, and one item whose string is empty and has no other value :)
declare variable $mk:XML :=
    <mkroot>{
        for $i in 1 to 1500
        return <mkitem mkn="{$i}" mks="k{$i}" mkd="{xs:date('2000-01-01') + xs:dayTimeDuration('P' || $i || 'D')}" mkx="{$i}.5"/>,
        <mkitem mks=""/>
    }</mkroot>;

(: the keys of a join: 1,100 references to the strings of the items :)
declare variable $mk:REFS := <mkrefs>{ for $i in 1 to 1100 return <mkref mkv="k{$i}"/> }</mkrefs>;

declare
    %test:setUp
function mk:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    for $c in $mk:COLLECTIONS
    let $name := "mk-" || $c
    return (
        xmldb:create-collection("/db", $name),
        if ($c = "none") then () else (
            xmldb:create-collection("/db/system/config/db", $name),
            xmldb:store("/db/system/config/db/" || $name, "collection.xconf", if ($c = "range") then $mk:RANGE else $mk:FIELD)
        ),
        xmldb:store("/db/" || $name, "items.xml", $mk:XML),
        xmldb:reindex("/db/" || $name)
    ),
    xmldb:create-collection("/db", "mk-refs"),
    xmldb:store("/db/mk-refs", "refs.xml", $mk:REFS)
};

declare
    %test:tearDown
function mk:tearDown() {
    for $c in $mk:COLLECTIONS
    return (
        xmldb:remove("/db/mk-" || $c),
        if ($c = "none") then () else xmldb:remove("/db/system/config/db/mk-" || $c)
    ),
    xmldb:remove("/db/mk-refs")
};

(: = with many keys, each collection; the answer without an index is the first pair of each test :)

declare
    %test:args("none", 342) %test:assertEquals(342)
    %test:args("range", 342) %test:assertEquals(342)
    %test:args("field", 342) %test:assertEquals(342)
    %test:args("none", 1025) %test:assertEquals(1025)
    %test:args("range", 1025) %test:assertEquals(1025)
    %test:args("field", 1025) %test:assertEquals(1025)
function mk:equal-integers($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkn = (1 to $k)])
};

declare
    %test:args("none", 342) %test:assertEquals(342)
    %test:args("range", 342) %test:assertEquals(342)
function mk:equal-dates($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkd = (for $i in 1 to $k return xs:date('2000-01-01') + xs:dayTimeDuration('P' || $i || 'D'))])
};

declare
    %test:args("none", 1025) %test:assertEquals(1025)
    %test:args("range", 1025) %test:assertEquals(1025)
function mk:equal-doubles($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkx = (for $i in 1 to $k return xs:double($i) + 0.5)])
};

declare
    %test:args("none", 1025) %test:assertEquals(1025)
    %test:args("range", 1025) %test:assertEquals(1025)
    %test:args("field", 1025) %test:assertEquals(1025)
function mk:equal-strings($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mks = (for $i in 1 to $k return "k" || $i)])
};

declare
    %test:args("none") %test:assertEquals(1100)
    %test:args("range") %test:assertEquals(1100)
    %test:args("field") %test:assertEquals(1100)
function mk:join($c as xs:string) {
    count(collection("/db/mk-" || $c)//mkitem[@mks = collection("/db/mk-refs")//mkref/@mkv])
};

declare
    %test:assertEquals(1025)
function mk:range-eq-function() {
    count(collection("/db/mk-range")//mkitem[range:eq(@mkn, 1 to 1025)])
};

declare
    %test:assertEquals(1025)
function mk:range-field-eq-function() {
    count(collection("/db/mk-field")//range:field-eq("mkfn", 1 to 1025))
};

(: != with many keys: two keys or more with different values leave out no node that has a value :)

declare
    %test:args("none", 1100) %test:assertEquals(1500)
    %test:args("range", 1100) %test:assertEquals(1500)
    %test:args("field", 1100) %test:assertEquals(1500)
function mk:not-equal-integers($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkn != (1 to $k)])
};

declare
    %test:args("none", 1100) %test:assertEquals(1501)
    %test:args("range", 1100) %test:assertEquals(1501)
    %test:args("field", 1100) %test:assertEquals(1501)
function mk:not-equal-strings($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mks != (for $i in 1 to $k return "k" || $i)])
};

(: the same key twice is one key: the node with that value is left out :)
declare
    %test:args("none") %test:assertEquals(1499)
    %test:args("range") %test:assertEquals(1499)
    %test:args("field") %test:assertEquals(1499)
function mk:not-equal-one-integer-twice($c as xs:string) {
    count(collection("/db/mk-" || $c)//mkitem[@mkn != (5, 5)])
};

declare
    %test:args("none") %test:assertEquals(1500)
    %test:args("range") %test:assertEquals(1500)
    %test:args("field") %test:assertEquals(1500)
function mk:not-equal-one-string-twice($c as xs:string) {
    count(collection("/db/mk-" || $c)//mkitem[@mks != ("k5", "k5")])
};

(: the empty string is a value: != finds it :)
declare
    %test:args("none") %test:assertEquals(1500)
    %test:args("range") %test:assertEquals(1500)
    %test:args("field") %test:assertEquals(1500)
function mk:not-equal-finds-the-empty-string($c as xs:string) {
    count(collection("/db/mk-" || $c)//mkitem[@mks != "k1"])
};

(: < and > with many keys: the comparison holds for one key, so the largest or the smallest key decides :)

declare
    %test:args("none", 342) %test:assertEquals(341)
    %test:args("range", 342) %test:assertEquals(341)
    %test:args("field", 342) %test:assertEquals(341)
    %test:args("none", 1100) %test:assertEquals(1099)
    %test:args("range", 1100) %test:assertEquals(1099)
function mk:less-than-integers($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkn < (1 to $k)])
};

declare
    %test:args("none", 1100) %test:assertEquals(1499)
    %test:args("range", 1100) %test:assertEquals(1499)
function mk:greater-than-integers($c as xs:string, $k as xs:integer) {
    count(collection("/db/mk-" || $c)//mkitem[@mkn > (1 to $k)])
};

(: the index answered :)

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:equal-integers-use-the-index() {
    count(collection("/db/mk-range")//mkitem[@mkn = (1 to 1025)])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:join-uses-the-index() {
    count(collection("/db/mk-range")//mkitem[@mks = collection("/db/mk-refs")//mkref/@mkv])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:field-join-uses-the-index() {
    count(collection("/db/mk-field")//mkitem[@mks = collection("/db/mk-refs")//mkref/@mkv])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:not-equal-uses-the-index() {
    count(collection("/db/mk-range")//mkitem[@mkn != (1 to 1100)])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:less-than-uses-the-index() {
    count(collection("/db/mk-range")//mkitem[@mkn < (1 to 342)])
};

(: the functions of the module with many patterns: k1000 to k2199 hold 501 of the strings :)

declare variable $mk:PATTERNS := for $i in 1000 to 2199 return string($i);

declare
    %test:assertEquals(501)
function mk:starts-with-without-index() {
    count(collection("/db/mk-none")//mkitem[some $p in $mk:PATTERNS satisfies starts-with(@mks, "k" || $p)])
};

declare
    %test:assertEquals(501)
function mk:starts-with-many-patterns() {
    count(collection("/db/mk-range")//mkitem[range:starts-with(@mks, $mk:PATTERNS ! ("k" || .))])
};

declare
    %test:assertEquals(501)
function mk:ends-with-without-index() {
    count(collection("/db/mk-none")//mkitem[some $p in $mk:PATTERNS satisfies ends-with(@mks, $p)])
};

declare
    %test:assertEquals(501)
function mk:ends-with-many-patterns() {
    count(collection("/db/mk-range")//mkitem[range:ends-with(@mks, $mk:PATTERNS)])
};

declare
    %test:assertEquals(501)
function mk:contains-without-index() {
    count(collection("/db/mk-none")//mkitem[some $p in $mk:PATTERNS satisfies contains(@mks, $p)])
};

declare
    %test:assertEquals(501)
function mk:contains-many-patterns() {
    count(collection("/db/mk-range")//mkitem[range:contains(@mks, $mk:PATTERNS)])
};

declare
    %test:assertEquals(501)
function mk:matches-without-index() {
    count(collection("/db/mk-none")//mkitem[some $p in $mk:PATTERNS satisfies matches(@mks, "^k" || $p || "$")])
};

declare
    %test:assertEquals(501)
function mk:matches-many-patterns() {
    count(collection("/db/mk-range")//mkitem[range:matches(@mks, $mk:PATTERNS ! ("k" || .))])
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function mk:many-patterns-use-the-index() {
    count(collection("/db/mk-range")//mkitem[range:starts-with(@mks, $mk:PATTERNS ! ("k" || .))])
};
