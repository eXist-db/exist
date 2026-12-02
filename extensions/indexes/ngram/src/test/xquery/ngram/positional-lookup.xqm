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
 : A position in a step that a ngram lookup pre-selects counts among all the items of the step, not among the ones the
 : index found (#7106). The answers name the plw that is found, in two plw whose values are in opposite orders, so that a
 : position taken among the hits gives a different plw. "The first that matches" puts the lookup before the position and
 : keeps the index.
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time.
 :)
module namespace npl="http://exist-db.org/xquery/ngram/positional-lookup/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";
import module namespace ngram="http://exist-db.org/xquery/ngram";

declare variable $npl:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><ngram qname="plid"/></index>
    </collection>;

declare
    %test:setUp
function npl:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "npl-ngram"),
    xmldb:store("/db/system/config/db/npl-ngram", "collection.xconf", $npl:CONFIG),
    xmldb:create-collection("/db", "npl-ngram"),
    xmldb:store("/db/npl-ngram", "d.xml",
        <doc>
            <plw n="1"><plid t="a">alpha</plid><plid t="b">beta</plid></plw>
            <plw n="2"><plid t="a">beta</plid><plid t="b">alpha</plid></plw>
        </doc>)
};

declare
    %test:tearDown
function npl:teardown() {
    xmldb:remove("/db/npl-ngram"),
    xmldb:remove("/db/system/config/db/npl-ngram")
};

(: a position before the lookup, in the compared path or in the step :)
declare %test:assertEquals("2") function npl:first-compared-answer() {
    util:eval("string-join(collection('/db/npl-ngram')//plw[ngram:contains(plid[1], 'beta')]/@n, ' ')")
};

declare %test:assertEquals("2") function npl:first-then-lookup-answer() {
    util:eval("string-join(collection('/db/npl-ngram')//plw[plid[1][ngram:contains(., 'beta')]]/@n, ' ')")
};

declare %test:assertEquals("1") function npl:second-then-lookup-answer() {
    util:eval("string-join(collection('/db/npl-ngram')//plw[plid[2][ngram:contains(., 'beta')]]/@n, ' ')")
};

declare %test:assertEquals("1") function npl:second-compared-answer() {
    util:eval("string-join(collection('/db/npl-ngram')//plw[ngram:contains(plid[2], 'beta')]/@n, ' ')")
};

declare %test:assertEquals("2") function npl:last-then-lookup-answer() {
    util:eval("string-join(collection('/db/npl-ngram')//plw[plid[last()][ngram:contains(., 'alpha')]]/@n, ' ')")
};

declare %test:assertEquals("1") function npl:variable-position-then-lookup-answer() {
    util:eval("let $p := 2 return string-join(collection('/db/npl-ngram')//plw[plid[$p][ngram:contains(., 'beta')]]/@n, ' ')")
};

(: the lookup before the position: the first that matches, asked per plw (a step applies a position after a filter across all its context nodes on stored nodes, #7107) :)
declare %test:assertEquals("b a") function npl:lookup-then-first-answer() {
    util:eval("string-join(for $w in collection('/db/npl-ngram')//plw return $w/plid[ngram:contains(., 'beta')][1]/@t, ' ')")
};

(: the index: kept where the lookup comes before the position, not pre-selected where a position comes first :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'ngram'][@optimization-level eq 'OPTIMIZED']")
function npl:lookup-then-first-uses-index() {
    collection('/db/npl-ngram')//plw/plid[ngram:contains(., 'beta')][1]
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'ngram'][@optimization-level eq 'OPTIMIZED']")
function npl:plain-lookup-uses-index() {
    collection('/db/npl-ngram')//plw/plid[ngram:contains(., 'beta')]
};

declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'ngram'][@optimization-level eq 'OPTIMIZED'])")
function npl:first-then-lookup-does-not-pre-select() {
    collection('/db/npl-ngram')//plw[plid[1][ngram:contains(., 'beta')]]
};
