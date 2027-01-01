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
 : A predicate filters what a step selects for each context node, so a position in a later predicate counts per context
 : node too (#7107): //plw/plid[@t][1] is the first plid with a t of each plw. On stored nodes the position was taken
 : across all the nodes the step selected, so only one plw kept a plid. The same nodes in memory are the oracle; one
 : parent (the shape of the 2007 fix that this one must keep) has the same answer either way.
 :)
module namespace pp="http://exist-db.org/xquery/position-after-predicate/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $pp:C := "/db/pp-test";

declare variable $pp:DOC :=
    <doc>
        <plw n="1"><plid t="a">id-7</plid><plid t="b">ID-X7</plid><plid>none</plid></plw>
        <plw n="2"><plid t="a">ID-X7</plid><plid t="b">id-7</plid></plw>
    </doc>;

(: nested: a div whose parent is a div; //div[@k][1] is the first div with a k of each parent, so both :)
declare variable $pp:NESTED := <body><div k="o"><div k="i"/></div><div/></body>;

declare variable $pp:ONE :=
    <elem1><elem2><elem3/></elem2><elem2><elem3>val1</elem3></elem2><elem2><elem3>val2</elem3></elem2></elem1>;

declare
    %test:setUp
function pp:setup() {
    xmldb:create-collection("/db", "pp-test"),
    xmldb:store($pp:C, "d.xml", $pp:DOC),
    xmldb:store($pp:C, "one.xml", $pp:ONE),
    xmldb:store($pp:C, "nested.xml", $pp:NESTED)
};

declare
    %test:tearDown
function pp:teardown() {
    xmldb:remove($pp:C)
};

declare %private function pp:stored() as element(doc) { doc($pp:C || "/d.xml")/doc };

(: stored, two parents :)
declare %test:assertEquals("b a") function pp:value-then-first-stored() {
    string-join(pp:stored()/plw/plid[. = 'ID-X7'][1]/@t, ' ')
};

declare %test:assertEquals("a a") function pp:attribute-then-first-stored() {
    string-join(pp:stored()/plw/plid[@t][1]/@t, ' ')
};

declare %test:assertEquals("b b") function pp:attribute-then-last-stored() {
    string-join(pp:stored()/plw/plid[@t][last()]/@t, ' ')
};

declare %test:assertEquals("b b") function pp:attribute-then-second-stored() {
    string-join(pp:stored()/plw/plid[@t][2]/@t, ' ')
};

declare %test:assertEquals("a a") function pp:attribute-then-position-function-stored() {
    string-join(pp:stored()/plw/plid[@t][position() = 1]/@t, ' ')
};

declare %test:assertEquals("a a") function pp:three-predicates-stored() {
    string-join(pp:stored()/plw/plid[@t][. != 'x'][1]/@t, ' ')
};

declare %test:assertEquals("a a") function pp:descendant-step-stored() {
    string-join(doc($pp:C || "/d.xml")//plid[@t][1]/@t, ' ')
};

(: the same in memory, the oracle :)
declare %test:assertEquals("b a") function pp:value-then-first-in-memory() {
    string-join($pp:DOC/plw/plid[. = 'ID-X7'][1]/@t, ' ')
};

declare %test:assertEquals("a a") function pp:attribute-then-first-in-memory() {
    string-join($pp:DOC/plw/plid[@t][1]/@t, ' ')
};

declare %test:assertEquals("b b") function pp:attribute-then-last-in-memory() {
    string-join($pp:DOC/plw/plid[@t][last()]/@t, ' ')
};

(: one parent: the first of the filtered children, as in the 2007 fix :)
declare %test:assertEquals("val1") function pp:one-parent-stored() {
    string(doc($pp:C || "/one.xml")/elem1/elem2[string-length(./elem3) > 0][1]/elem3)
};

declare %test:assertEquals("2") function pp:one-parent-count-stored() {
    count(doc($pp:C || "/one.xml")/elem1/elem2[string-length(./elem3) > 0])
};

(: nested elements of one name, in a // step: each parent has one div with a k, so [1] keeps both and [2] none :)
declare %test:assertEquals("o i") function pp:nested-first-stored() {
    string-join(doc($pp:C || "/nested.xml")//div[@k][1]/@k, ' ')
};

declare %test:assertEquals(0) function pp:nested-second-stored() {
    count(doc($pp:C || "/nested.xml")//div[@k][2])
};

declare %test:assertEquals("o i") function pp:nested-first-in-memory() {
    string-join($pp:NESTED//div[@k][1]/@k, ' ')
};

declare %test:assertEquals("o") function pp:nested-first-of-all-stored() {
    string-join((doc($pp:C || "/nested.xml")//div[@k])[1]/@k, ' ')
};
