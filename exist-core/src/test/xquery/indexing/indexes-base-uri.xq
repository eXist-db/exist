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

module namespace but="http://exist-db.org/xquery/indexes/base-uri-test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $but:XML := <item/>;

declare variable $but:test-col-name := "but";
declare variable $but:test-col-uri := "/db/" || $but:test-col-name;
(: each test works in a folder of its own: setUp and tearDown run once for the file, not once per test :)
declare %private function but:fixture($name as xs:string) as xs:string {
    let $root := xmldb:create-collection($but:test-col-uri, $name)
    let $a := xmldb:create-collection($root, "a")
    let $b := xmldb:create-collection($root, "b")
    let $data := xmldb:create-collection($a, "data")
    let $doc := xmldb:store($data, "test.xml", $but:XML)
    return $root
};

declare
    %test:setUp
function but:setup() {
    xmldb:create-collection("/db", $but:test-col-name)
};

declare
    %test:tearDown
function but:tearDown() {
    xmldb:remove($but:test-col-uri)
};

declare
    %test:assertEquals("/db/but/collection-copy/a/data/test.xml", "/db/but/collection-copy/a/data/test.xml", "/db/but/collection-copy/b/data/test.xml")
function but:base-uri-after-collection-copy() {
    let $root := but:fixture("collection-copy")
    let $before := collection($root)/item/base-uri(.)
    let $done := xmldb:copy-collection($root || "/a/data", $root || "/b")
    (: the order of documents in different collections is not defined :)
    return ($before, sort(collection($root)/item/base-uri(.)))
};

declare
    %test:assertEquals("/db/but/collection-move/a/data/test.xml", "/db/but/collection-move/b/data/test.xml")
function but:base-uri-after-collection-move() {
    let $root := but:fixture("collection-move")
    let $before := collection($root)/item/base-uri(.)
    let $done := xmldb:move($root || "/a/data", $root || "/b")
    (: the order of documents in different collections is not defined :)
    return ($before, sort(collection($root)/item/base-uri(.)))
};

declare
    %test:assertEquals("/db/but/resource-copy/a/data/test.xml", "/db/but/resource-copy/a/data/test.xml", "/db/but/resource-copy/b/test.xml")
function but:base-uri-after-resource-copy() {
    let $root := but:fixture("resource-copy")
    let $before := collection($root)/item/base-uri(.)
    let $done := xmldb:copy-resource($root || "/a/data", "test.xml", $root || "/b", ())
    (: the order of documents in different collections is not defined :)
    return ($before, sort(collection($root)/item/base-uri(.)))
};

declare
    %test:assertEquals("/db/but/resource-move/a/data/test.xml", "/db/but/resource-move/b/test.xml")
function but:base-uri-after-resource-move() {
    let $root := but:fixture("resource-move")
    let $before := collection($root)/item/base-uri(.)
    let $done := xmldb:move($root || "/a/data", $root || "/b", "test.xml")
    (: the order of documents in different collections is not defined :)
    return ($before, sort(collection($root)/item/base-uri(.)))
};
