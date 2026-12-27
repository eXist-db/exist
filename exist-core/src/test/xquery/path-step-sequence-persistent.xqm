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
 : A path step that is a sequence of expressions, such as a/(b, @n), or a function call returns the nodes of a stored
 : document in document order and without duplicates, whatever order it lists them in.
 : See https://github.com/eXist-db/exist/issues/7184
 :)
module namespace pssp = "http://exist-db.org/xquery/test/path-step-sequence-persistent";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

declare variable $pssp:COLLECTION := "/db/test-path-step-sequence-persistent";

declare
    %test:setUp
function pssp:setup() {
    xmldb:create-collection("/db", substring-after($pssp:COLLECTION, "/db/")),
    xmldb:store($pssp:COLLECTION, "a.xml", <r><a n="a1"><b n="1"/><b n="2"/></a><a n="a2"><b n="3"/></a></r>),
    xmldb:store($pssp:COLLECTION, "b.xml", <r><b/><c/><d/></r>)
};

declare
    %test:tearDown
function pssp:tearDown() {
    xmldb:remove($pssp:COLLECTION)
};

declare %private function pssp:n($nodes as node()*) as xs:string* {
    $nodes ! (name() || "=" || (self::attribute(), @n)[1])
};

declare %private function pssp:children-in-reverse($r as element(r)) as element()* {
    ($r/d, $r/c, $r/b)
};

declare
    %test:assertEquals("n=a1", "b=1", "b=2")
function pssp:attribute-before-children() {
    pssp:n(doc($pssp:COLLECTION || "/a.xml")/r/a[1]/(b, @n))
};

declare
    %test:assertEquals("n=a1", "b=1", "b=2", "n=a2", "b=3")
function pssp:attribute-before-children-of-each-context-node() {
    pssp:n(doc($pssp:COLLECTION || "/a.xml")/r/a/(b, @n))
};

declare
    %test:assertEquals("n=a1", "b=1", "n=1", "b=2", "n=2", "n=a2", "b=3", "n=3")
function pssp:descendants() {
    pssp:n(doc($pssp:COLLECTION || "/a.xml")//(b, @n))
};

declare
    %test:assertEquals("b", "c", "d")
function pssp:elements-in-reverse-order() {
    doc($pssp:COLLECTION || "/b.xml")/r/(d, c, b) ! name()
};

declare
    %test:assertEquals("b", "c", "d")
function pssp:duplicates() {
    doc($pssp:COLLECTION || "/b.xml")/r/(d, c, b, d) ! name()
};

declare
    %test:assertEquals("b", "c", "d")
function pssp:step-evaluated-for-each-node() {
    doc($pssp:COLLECTION || "/b.xml")/r/(d, c, b)/. ! name()
};

declare
    %test:assertEquals("b", "c", "d")
function pssp:function-call-step() {
    doc($pssp:COLLECTION || "/b.xml")/r/pssp:children-in-reverse(.) ! name()
};

declare
    %test:assertEquals("b", "c")
function pssp:map-for-each-step() {
    doc($pssp:COLLECTION || "/b.xml")/r/map:for-each(map { 1: . }, function($k, $v) { $v/c, $v/b }) ! name()
};

declare
    %test:assertEquals("b", "c", "d")
function pssp:order-by-step() {
    doc($pssp:COLLECTION || "/b.xml")/r/(for $n in * order by name($n) descending return $n) ! name()
};

declare
    %test:assertEquals("c", "d")
function pssp:subsequence-step() {
    doc($pssp:COLLECTION || "/b.xml")/r/subsequence((d, c, b), 1, 2) ! name()
};
