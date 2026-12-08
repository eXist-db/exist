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
 : A predicate is evaluated once per item of its context, with that item as the focus
 : (XPath 3.1 §3.2.1). A for or let clause in it keeps that focus, and a predicate value that
 : is a single number selects the item only if it equals the item's own position.
 : See https://github.com/eXist-db/exist/issues/6832.
 :)
module namespace pf="http://exist-db.org/xquery/test/predicate-focus";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $pf:COLL := "/db/test-predicate-focus";

declare
    %test:setUp
function pf:setup() {
    xmldb:create-collection("/db", "test-predicate-focus"),
    for $name in ("a", "b", "c")
    return xmldb:store($pf:COLL, $name || ".xml", <article><name>{$name}</name></article>)
};

declare
    %test:tearDown
function pf:teardown() {
    xmldb:remove($pf:COLL)
};

declare
    %test:assertEquals(3)
function pf:for-in-predicate-stored() {
    count(collection($pf:COLL)//article[exists(for $i in 1 to 2 return .)])
};

declare
    %test:assertEquals(2)
function pf:for-in-predicate-in-memory() {
    count((<a/>, <b/>)[exists(for $i in 1 to 2 return .)])
};

declare
    %test:assertEquals("a", "b", "c")
function pf:for-return-clause-sees-candidate() {
    (: the documents' order depends on the ids they were given, so the names are sorted :)
    sort(collection($pf:COLL)//article[for $i in 1 return name = name]/name/string())
};

declare
    %test:assertEquals(2)
function pf:let-bound-to-context-item() {
    (3, 2, 1)[let $x := . return $x]
};

declare
    %test:assertEquals(3)
function pf:let-in-predicate-stored() {
    count(collection($pf:COLL)//article[let $n := string(name) return $n = name])
};

declare
    %test:assertEquals(2)
function pf:numeric-value-is-compared-to-position() {
    (3, 2, 1)[.]
};

declare
    %test:assertEquals(1)
function pf:numeric-value-selects-only-its-own-position() {
    count((2, 2, 2)[.])
};

(: the value is compared to the position with eq, so the decimal is not rounded to 2 :)
declare
    %test:assertEquals(1, 3)
function pf:numeric-value-is-compared-exactly() {
    (1, 2.0000000000000001, 3)[.]
};

declare
    %test:assertEquals(1, 2)
function pf:numeric-value-nan-selects-nothing() {
    (1, 2, xs:double("NaN"))[.]
};

declare
    %test:assertEquals("3")
function pf:numeric-attribute-value() {
    (<r><a n="2"/><a n="1"/><a n="3"/></r>/a)[xs:integer(@n)]/@n/string()
};

(: on a reverse axis, positions count from the context node backwards: b is 1, a is 2 :)
declare
    %test:assertEmpty
function pf:numeric-value-on-reverse-axis() {
    <r><a n="1"/><b n="2"/><c/></r>/c/preceding-sibling::*[xs:integer(@n)]
};

declare
    %test:assertEquals(6, 6, 7)
function pf:positional-predicates-unchanged() {
    (5, 6, 7)[2], (5, 6, 7)[position() = 2], (5, 6, 7)[last()]
};

declare
    %test:assertEquals(1, 2)
function pf:where-expression-sees-candidate() {
    (1, 2, 3)[exists(for $x in (1, 2) where $x = . return $x)]
};

declare
    %test:assertEquals(2)
function pf:where-return-clause-sees-candidate() {
    (1, 2, 3)[for $x in (1) where $x > 0 return . = 2]
};

declare
    %test:assertEquals(2)
function pf:group-by-key-sees-candidate() {
    (1, 2, 3)[for $x in (1, 2) group by $k := . return $k = 2]
};

declare
    %test:assertEquals(2)
function pf:group-by-return-clause-sees-candidate() {
    (1, 2, 3)[for $x in (1) group by $g := $x return . = 2]
};

declare
    %test:assertEquals("3,2,1", "3,1,2", "1,2,3")
function pf:order-by-key-sees-focus() {
    (1, 2, 3) ! string-join(for $x in (3, 1, 2) order by ($x = .) return string($x), ",")
};

declare
    %test:assertEquals(2)
function pf:order-by-return-clause-sees-candidate() {
    (1, 2, 3)[for $x in (1) order by $x return . = 2]
};

declare
    %test:assertEquals(1, 2)
function pf:for-let-where-chain-sees-candidate() {
    (1, 2, 3)[exists(for $x in (1, 2) let $y := . where $x = $y return $x)]
};

declare
    %test:assertEquals(2)
function pf:count-return-clause-sees-candidate() {
    (1, 2, 3)[for $x in (1) count $c return . = 2]
};

declare
    %test:assertEquals(2)
function pf:window-return-clause-sees-candidate() {
    (1, 2, 3)[for tumbling window $w in (1) start when true() return . = 2]
};

(: A group by clause checks its keys before anything else, also when the FLWOR expression starts with let :)

declare
    %test:assertEquals("More than a grouping item.")
function pf:group-by-key-with-two-items-is-caught() {
    try { let $x := (1, 2)[position() < 3] group by $x return $x }
    catch err:XPTY0004 { "More than a grouping item." }
};

declare
    %test:assertError("XPTY0004")
function pf:group-by-key-with-two-items() {
    let $x := (1, 2) group by $x return $x
};

(: https://github.com/eXist-db/exist/issues/5236 :)
declare
    %test:assertEquals(10, 20, 30)
function pf:let-then-group-by() {
    let $x := (10, 20, 30)
    group by $y := $x < 30
    return $x
};

declare
    %test:assertEquals(1)
function pf:let-then-group-by-on-the-let-variable() {
    let $x := 1 group by $x return $x
};

declare
    %test:assertEquals(3, 2, 1, 0)
function pf:let-then-group-by-in-a-recursive-function() {
    pf:group-down(3)
};

declare %private function pf:group-down($n as xs:integer) {
    let $x := $n
    group by $x
    return ($x, if ($x > 0) then pf:group-down($x - 1) else ())
};

(: An order by clause evaluates its keys with the focus of the FLWOR expression, not with the bound item :)
declare
    %test:assertError("XPDY0002")
function pf:order-by-key-does-not-use-the-bound-item() {
    for $a in <r><a><t>b</t></a><a><t>a</t></a></r>/a
    order by t
    return $a/t/string()
};

(: https://github.com/eXist-db/exist/issues/4652 :)
declare
    %test:assertEmpty
function pf:cast-position-past-the-end() {
    "hello"[xs:integer("2")]
};

declare
    %test:assertEquals("1")
function pf:cast-of-an-attribute-past-the-end() {
    let $d := document { <books><book n="1"><author/></book><book n="2"/><book n="3"><author/></book></books> }
    return $d//book[author][xs:integer(@n)]/@n/string()
};
