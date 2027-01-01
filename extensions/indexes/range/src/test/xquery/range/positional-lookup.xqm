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

(:
 : A position in a step that a range lookup pre-selects counts among all the items of the step, not among the ones the
 : index found (#7106). zzw[zzid[1] = 'x'] and zzw[zzid[1][. = 'x']] ask about the first zzid of each zzw; the index
 : finds the zzid elements with the value, and a position applied to those is a different question. The answers below
 : name the plw that is found, in two plw whose values are in opposite orders, so that a position taken among the hits
 : gives a different plw. "The first that matches", zzid[. = 'x'][1], puts the lookup before the position and keeps the
 : index.
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time, and the database's trace would
 : show their index uses too, or lose this one when another file clears it.
 :)
module namespace pl="http://exist-db.org/xquery/range/positional-lookup/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $pl:C := "/db/pl-range";

declare variable $pl:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range>
            <create qname="plid" type="xs:string"/>
        </range></index>
    </collection>;

declare
    %test:setUp
function pl:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "pl-range"),
    xmldb:store("/db/system/config/db/pl-range", "collection.xconf", $pl:CONFIG),
    xmldb:create-collection("/db", "pl-range"),
    xmldb:store($pl:C, "d.xml",
        <doc>
            <plw n="1"><plid t="a">id-7</plid><plid t="b">ID-X7</plid></plw>
            <plw n="2"><plid t="a">ID-X7</plid><plid t="b">id-7</plid></plw>
        </doc>)
};

declare
    %test:tearDown
function pl:teardown() {
    xmldb:remove($pl:C),
    xmldb:remove("/db/system/config/db/pl-range")
};

declare variable $pl:SRC := "collection('/db/pl-range')//plw";

(: a position before the comparison, in the compared path or in the step :)
declare %test:assertEquals("2") function pl:first-compared-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[1] = 'ID-X7']/@n, ' ')")
};

declare %test:assertEquals("2") function pl:first-then-eq-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[1][. = 'ID-X7']]/@n, ' ')")
};

declare %test:assertEquals("2") function pl:first-then-matches-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[1][matches(., '^ID-X7$')]]/@n, ' ')")
};

declare %test:assertEquals("1") function pl:second-then-eq-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[2][. = 'ID-X7']]/@n, ' ')")
};

declare %test:assertEquals("2") function pl:last-then-eq-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[last()][. = 'id-7']]/@n, ' ')")
};

declare %test:assertEquals("1") function pl:position-function-then-eq-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[position() = 2][. = 'ID-X7']]/@n, ' ')")
};

declare %test:assertEquals("1") function pl:variable-position-then-eq-answer() {
    util:eval("let $p := 2 return string-join(" || $pl:SRC || "[plid[$p][. = 'ID-X7']]/@n, ' ')")
};

declare %test:assertEquals("1") function pl:second-compared-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[2] = 'ID-X7']/@n, ' ')")
};

(: the comparison before the position: the first that matches, per plw and over all. Per plw it is asked for each plw
 : on its own: on stored nodes a path step applies a position after a filter across all its context nodes, not per parent,
 : with or without an index, a separate bug :)
declare %test:assertEquals("b a") function pl:eq-then-first-answer() {
    util:eval("string-join(for $w in " || $pl:SRC || " return $w/plid[. = 'ID-X7'][1]/@t, ' ')")
};

declare %test:assertEquals("b") function pl:first-of-all-matches-answer() {
    util:eval("string-join((" || $pl:SRC || "/plid[. = 'ID-X7'])[1]/@t, ' ')")
};

(: a predicate of the compared path that is not a position is applied to the hits, which gives the same answer :)
declare %test:assertEquals("2") function pl:attribute-filter-compared-answer() {
    util:eval("string-join(" || $pl:SRC || "[plid[@t = 'a'] = 'ID-X7']/@n, ' ')")
};

(: the index: kept where the lookup comes before the position, not used where a position comes first :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function pl:eq-then-first-uses-index() {
    collection('/db/pl-range')//plw/plid[. = 'ID-X7'][1]
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function pl:plain-comparison-uses-index() {
    collection('/db/pl-range')//plw[plid = 'ID-X7']
};

declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function pl:first-then-eq-does-not-use-index() {
    collection('/db/pl-range')//plw[plid[1][. = 'ID-X7']]
};
