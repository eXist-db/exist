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
 : A predicate whose expression is a simple map selects the context nodes for which the map returns nodes, never the
 : nodes the map returns, on a stored document as on a constructed one. A named self step in a nested predicate keeps
 : its context too.
 : See https://github.com/eXist-db/exist/issues/7187
 :)
module namespace smpp = "http://exist-db.org/xquery/test/simple-map-predicate-persistent";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

declare variable $smpp:COLLECTION := "/db/test-simple-map-predicate-persistent";

declare variable $smpp:DATA :=
    <wrap><item n="1"><t k="v">hit</t></item><other n="2"><t>hit</t></other><none n="3"/></wrap>;

declare variable $smpp:TWO-CHILDREN := <wrap><pair><t>hit</t><t/></pair><none/></wrap>;

declare variable $smpp:NESTED := <root><a n="1"><b><c>1</c></b></a><a n="2"><b><c>2</c></b></a></root>;

declare
    %test:setUp
function smpp:setup() {
    xmldb:create-collection("/db", substring-after($smpp:COLLECTION, "/db/")),
    xmldb:store($smpp:COLLECTION, "test.xml", $smpp:DATA),
    xmldb:store($smpp:COLLECTION, "two-children.xml", $smpp:TWO-CHILDREN),
    xmldb:store($smpp:COLLECTION, "nested.xml", $smpp:NESTED)
};

declare
    %test:tearDown
function smpp:tearDown() {
    xmldb:remove($smpp:COLLECTION)
};

declare %private function smpp:doc() as document-node() {
    smpp:doc("test.xml")
};

declare %private function smpp:doc($name as xs:string) as document-node() {
    doc($smpp:COLLECTION || "/" || $name)
};

declare
    %test:assertEquals("item", "other")
function smpp:wildcard-step() {
    smpp:doc()/wrap/*[t ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:descendant-wildcard-step() {
    smpp:doc()//*[t ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:filtered-left-side() {
    smpp:doc()/wrap/*[t[. = "hit"] ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:union-with-empty() {
    (smpp:doc()/wrap/*[t ! .] | ()) ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:child-step-on-right-side() {
    smpp:doc()/wrap/*[t ! text()] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:parent-step-on-right-side() {
    smpp:doc()/wrap/*[t ! ..] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:self-step-on-right-side() {
    smpp:doc()/wrap/*[t ! self::t] ! name()
};

declare
    %test:assertEquals("item")
function smpp:predicate-on-right-side() {
    smpp:doc()/wrap/*[t ! .[@k = "v"]] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:where-clause() {
    for $e in smpp:doc()/wrap/*
    where $e/t ! .[. = "hit"]
    return name($e)
};

declare
    %test:assertEquals("item")
function smpp:name-test() {
    smpp:doc()/wrap/item[t ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:union-step() {
    smpp:doc()/wrap/(item | other)[t ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:wildcard-step-not-optimized() {
    (# exist:optimize enable=no #) {
        smpp:doc()/wrap/*[t ! .] ! name()
    }
};

declare
    %test:assertEquals("item", "other")
function smpp:wildcard-step-in-memory() {
    document { $smpp:DATA }/wrap/*[t ! .] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:general-comparison() {
    smpp:doc()/wrap/*[(t ! .) = "hit"] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:general-comparison-reversed() {
    smpp:doc()/wrap/*["hit" = (t ! .)] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:value-comparison() {
    smpp:doc()/wrap/*[(t ! .) eq "hit"] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:general-comparison-atomic-on-right-side() {
    smpp:doc()/wrap/*[(t ! string()) = "hit"] ! name()
};

declare
    %test:assertEquals("item", "other")
function smpp:general-comparison-parent-step-on-right-side() {
    smpp:doc()/wrap/*[(t ! ..) = "hit"] ! name()
};

declare
    %test:assertEquals("pair")
function smpp:general-comparison-same-parent-twice() {
    smpp:doc("two-children.xml")/wrap/*[(t ! ..) = "hit"] ! name()
};

declare
    %test:assertEquals("pair")
function smpp:where-clause-same-parent-twice() {
    for $e in smpp:doc("two-children.xml")/wrap/*
    where ($e/t ! ..) = "hit"
    return name($e)
};

declare
    %test:assertEquals("1")
function smpp:self-step-in-nested-predicate() {
    smpp:doc("nested.xml")//a[b/self::b[c = 1]] ! @n/string()
};
