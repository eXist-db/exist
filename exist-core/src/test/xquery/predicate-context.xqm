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
 : A predicate answers the same over a stored document as over the same nodes in memory, also where one node is a
 : context node more than once.
 :)
module namespace t = "http://exist-db.org/xquery/test/predicate-context";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

declare variable $t:XML := document {
    <doc><div n="outer"><head>x</head><div n="inner"><head>x</head><p>y</p><p>z</p></div><p>y</p></div><div n="last"><p>z</p></div></doc>
};

declare variable $t:COLLECTION := "/db/test-predicate-context";

declare
    %test:setUp
function t:setup() {
    xmldb:create-collection("/db", "test-predicate-context"),
    xmldb:store($t:COLLECTION, "test.xml", $t:XML)
};

declare
    %test:tearDown
function t:tear-down() {
    xmldb:remove($t:COLLECTION)
};

(: empty when the stored document and the one in memory give the same answer, else both answers :)
declare %private function t:difference($query as function(*)) {
    let $stored := string-join($query(doc($t:COLLECTION || "/test.xml")) ! string(), " ")
    let $memory := string-join($query($t:XML) ! string(), " ")
    return
        if ($stored eq $memory) then () else "stored: " || $stored || " | memory: " || $memory
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:nested-predicate() {
    t:difference(function($d) { $d//div[.//p[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:child-predicate() {
    t:difference(function($d) { $d//div[p[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:two-predicates() {
    t:difference(function($d) { $d//div[p[. = "z"]][head]/@n })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:step-after() {
    t:difference(function($d) { $d//div[.//p[. = "z"]]/head })
};

declare
    %test:assertEmpty
function t:and() {
    t:difference(function($d) { $d//div[p[. = "y"] and p[. = "z"]]/@n })
};

declare
    %test:assertEmpty
function t:doubly-nested() {
    t:difference(function($d) { $d//div[.//div[.//p[. = "y"]]]/@n })
};

declare
    %test:assertEmpty
function t:parent-in-predicate() {
    t:difference(function($d) { $d//p[..[@n = "inner"]] })
};

declare
    %test:assertEmpty
function t:ancestor-in-predicate() {
    t:difference(function($d) { $d//p[ancestor::div[head = "x"]] })
};

declare
    %test:assertEmpty
function t:not() {
    t:difference(function($d) { $d//div[not(.//p[. = "z"])]/@n })
};

declare
    %test:assertEmpty
function t:or() {
    t:difference(function($d) { $d//div[.//p[. = "y"] or head[. = "x"]]/@n })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:sibling() {
    t:difference(function($d) { $d//div[.//p[. = "y"]/following-sibling::p]/@n })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:predicate-twice() {
    t:difference(function($d) { $d//div[.//p[. = "y"]][.//p[. = "z"]]/@n })
};

declare
    %test:assertEmpty
function t:count() {
    t:difference(function($d) { $d//div[count(.//p[. = "y"]) > 1]/@n })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:back-up() {
    t:difference(function($d) { $d//div[.//p[. = "y"]/../@n = "inner"]/@n })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:variable() {
    t:difference(function($d) { let $v := $d//div return ($v[.//p[. = "y"]]/@n, $v[p[. = "z"]]/@n, $v/@n) })
};

declare
    %test:pending("#6935")
    %test:assertEmpty
function t:variable-twice() {
    t:difference(function($d) { let $v := $d//div return ($v[.//p[. = "y"]][.//p[. = "y"]]/@n, $v[p]/p) })
};

declare
    %test:assertEmpty
function t:wildcard() {
    t:difference(function($d) { $d//*[*[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:wildcard-self() {
    t:difference(function($d) { $d//div[*[.]]/@n })
};

(: a where clause runs on everything its variable is bound to: a path from that variable is found from there :)
declare
    %test:assertEmpty
function t:where-clause-over-a-variable() {
    t:difference(function($d) {
        (
            count(for $p in $d//p where $p/text() eq "x" return $p),
            count(for $v in $d//div where $v/@n eq "1" return $v),
            count(for $p in $d//p where $p/text() = "x" return $p),
            count(for $p in $d//p where not($p/text() = "x") return $p),
            count(for $v in $d//div where not($v/head) return $v)
        )
    })
};

(: the answers over the stored document and over the nodes in memory :)
declare %private function t:both($query as function(*)) {
    string-join($query(doc($t:COLLECTION || "/test.xml")) ! string(), " "),
    string-join($query($t:XML) ! string(), " ")
};

(: a let clause binds a variable and leaves the focus alone: a predicate reads each item through it :)
declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-a-child() {
    t:both(function($d) { $d//div[let $v := 1 return head]/@n })
};

declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-a-path-from-the-item() {
    t:both(function($d) { $d//div[let $v := 1 return ./head]/@n })
};

declare
    %test:assertEquals("div", "div")
function t:let-returns-an-attribute() {
    t:both(function($d) { $d/doc/div/*[let $v := 1 return @n]/local-name() })
};

declare
    %test:assertEquals("inner last", "inner last")
function t:let-binds-a-search-key() {
    t:both(function($d) { $d//div[let $v := "z" return p = $v]/@n })
};

declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-its-variable() {
    t:both(function($d) { $d//div[let $v := head return $v]/@n })
};
