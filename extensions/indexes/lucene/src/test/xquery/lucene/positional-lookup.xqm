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
 : A position in a step that a Lucene lookup pre-selects counts among all the items of the step, not among the ones the
 : index found (#7106). The answers name the plw that is found, in two plw whose values are in opposite orders, so that a
 : position taken among the hits gives a different plw. "The first that matches" puts the lookup before the position and
 : keeps the index.
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time.
 :)
module namespace lpl="http://exist-db.org/xquery/lucene/positional-lookup/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";
import module namespace ft="http://exist-db.org/xquery/lucene";

declare variable $lpl:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><lucene><text qname="plid"/></lucene></index>
    </collection>;

declare
    %test:setUp
function lpl:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "lpl-lucene"),
    xmldb:store("/db/system/config/db/lpl-lucene", "collection.xconf", $lpl:CONFIG),
    xmldb:create-collection("/db", "lpl-lucene"),
    xmldb:store("/db/lpl-lucene", "d.xml",
        <doc>
            <plw n="1"><plid t="a">alpha</plid><plid t="b">beta</plid></plw>
            <plw n="2"><plid t="a">beta</plid><plid t="b">alpha</plid></plw>
        </doc>)
};

declare
    %test:tearDown
function lpl:teardown() {
    xmldb:remove("/db/lpl-lucene"),
    xmldb:remove("/db/system/config/db/lpl-lucene")
};

(: a position before the lookup, in the compared path or in the step :)
declare %test:assertEquals("2") function lpl:first-compared-answer() {
    util:eval("string-join(collection('/db/lpl-lucene')//plw[ft:query(plid[1], 'beta')]/@n, ' ')")
};

declare %test:assertEquals("2") function lpl:first-then-lookup-answer() {
    util:eval("string-join(collection('/db/lpl-lucene')//plw[plid[1][ft:query(., 'beta')]]/@n, ' ')")
};

declare %test:assertEquals("1") function lpl:second-then-lookup-answer() {
    util:eval("string-join(collection('/db/lpl-lucene')//plw[plid[2][ft:query(., 'beta')]]/@n, ' ')")
};

declare %test:assertEquals("1") function lpl:second-compared-answer() {
    util:eval("string-join(collection('/db/lpl-lucene')//plw[ft:query(plid[2], 'beta')]/@n, ' ')")
};

declare %test:assertEquals("2") function lpl:last-then-lookup-answer() {
    util:eval("string-join(collection('/db/lpl-lucene')//plw[plid[last()][ft:query(., 'alpha')]]/@n, ' ')")
};

declare %test:assertEquals("1") function lpl:variable-position-then-lookup-answer() {
    util:eval("let $p := 2 return string-join(collection('/db/lpl-lucene')//plw[plid[$p][ft:query(., 'beta')]]/@n, ' ')")
};

(: the lookup before the position: the first that matches, asked per plw (a step applies a position after a filter across all its context nodes on stored nodes, #7107) :)
declare %test:assertEquals("b a") function lpl:lookup-then-first-answer() {
    util:eval("string-join(for $w in collection('/db/lpl-lucene')//plw return $w/plid[ft:query(., 'beta')][1]/@t, ' ')")
};

(: the index: kept where the lookup comes before the position, not pre-selected where a position comes first :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'lucene'][@optimization-level eq 'OPTIMIZED']")
function lpl:lookup-then-first-uses-index() {
    collection('/db/lpl-lucene')//plw/plid[ft:query(., 'beta')][1]
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'lucene'][@optimization-level eq 'OPTIMIZED']")
function lpl:plain-lookup-uses-index() {
    collection('/db/lpl-lucene')//plw/plid[ft:query(., 'beta')]
};

declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'lucene'][@optimization-level eq 'OPTIMIZED'])")
function lpl:first-then-lookup-does-not-pre-select() {
    collection('/db/lpl-lucene')//plw[plid[1][ft:query(., 'beta')]]
};
