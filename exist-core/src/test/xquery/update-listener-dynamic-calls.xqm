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
 : A sibling step caches the elements it looked up in the structural index, and its update listener
 : clears that cache when a document it read is updated. A function item resets the function body
 : after every call, and the step keeps its listener across those resets: these tests check that
 : the listener still clears the cache, so a read after an update sees the update, however many
 : times the function was called.
 :)
module namespace uldc="http://exist-db.org/xquery/test/update-listener-dynamic-calls";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $uldc:COLLECTION := "/db/test-update-listener-dynamic-calls";
declare variable $uldc:CALLS := 20;

declare
    %test:setUp
function uldc:setup() {
    xmldb:create-collection("/db", "test-update-listener-dynamic-calls")
};

declare
    %test:tearDown
function uldc:tearDown() {
    xmldb:remove($uldc:COLLECTION)
};

declare %private function uldc:store($name as xs:string) as document-node() {
    doc(xmldb:store($uldc:COLLECTION, $name, <data><a/><b/></data>))
};

(:~
 : Reads the same step twice, with an insert of one more sibling between the reads, and returns
 : how many more siblings the second read saw than the first: 1, if the cache was cleared.
 :)
declare %private function uldc:read-update-read($doc as document-node()) as xs:integer {
    let $counts :=
        for $i in 1 to 2
        return (
            if ($i eq 2) then update insert <b/> into $doc/data else (),
            count($doc/data/a/following-sibling::b)
        )
    return $counts[2] - $counts[1]
};

declare
    %test:assertEquals(20)
function uldc:read-after-update-through-function-item() {
    let $doc := uldc:store("function-item.xml")
    let $f := uldc:read-update-read#1
    return sum(for $n in 1 to $uldc:CALLS return $f($doc))
};

declare
    %test:assertEquals(20)
function uldc:read-after-update-through-inline-function() {
    let $doc := uldc:store("inline-function.xml")
    let $f := function($d) { uldc:read-update-read($d) }
    return sum(for $n in 1 to $uldc:CALLS return $f($doc))
};

(:~ the same, in code util:eval compiles and runs in a context of its own, and caches :)
declare
    %test:assertEquals(20)
function uldc:read-after-update-in-eval-with-own-context() {
    let $doc := uldc:store("eval.xml")
    let $uri := document-uri($doc)
    let $query :=
        "let $doc := doc('" || $uri || "')
         let $counts :=
             for $i in 1 to 2
             return (
                 if ($i eq 2) then update insert <b/> into $doc/data else (),
                 count($doc/data/a/following-sibling::b)
             )
         return $counts[2] - $counts[1]"
    let $f := function() { util:eval-with-context($query, <static-context/>, true()) }
    return sum(for $n in 1 to $uldc:CALLS return $f())
};

(:~ an update made outside the eval, between two calls of it, is seen by the next call :)
declare
    %test:assertEquals("2 3 4 5 6")
function uldc:eval-with-own-context-sees-outer-update() {
    let $doc := uldc:store("eval-outer.xml")
    let $uri := document-uri($doc)
    let $query := "count(doc('" || $uri || "')/data/a/following-sibling::b)"
    let $f := function() { util:eval-with-context($query, <static-context/>, true()) }
    return string-join(
        for $n in 1 to 5
        return (update insert <b/> into $doc/data, $f()),
        " "
    )
};
