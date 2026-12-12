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
 : A function item that has called itself through a dynamic call is evaluated when it is called
 : again, not when its result is read: a later update in the same query does not change what the
 : earlier call returned.
 :)
module namespace fir="http://exist-db.org/xquery/test/function-item-recursion";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $fir:COLLECTION := "/db/function-item-recursion";
declare variable $fir:DOC := $fir:COLLECTION || "/d.xml";

declare
    %test:setUp
function fir:setup() {
    xmldb:create-collection("/db", "function-item-recursion")
};

declare
    %test:tearDown
function fir:cleanup() {
    xmldb:remove($fir:COLLECTION)
};

declare %private function fir:store($count as xs:integer) {
    xmldb:store($fir:COLLECTION, "d.xml", <doc>{ for $i in 1 to $count return <p/> }</doc>)
};

declare %private function fir:count($f as function(*), $n as xs:integer) {
    count(doc($fir:DOC)//p), if ($n > 0) then $f($f, $n - 1) else ()
};

declare
    %test:assertEquals("1 1 1", "2 2 2")
function fir:second-call-before-store() {
    let $_ := fir:store(1)
    let $f := fir:count#2
    let $first := $f($f, 2)
    let $_ := fir:store(2)
    let $second := $f($f, 2)
    let $_ := fir:store(5)
    return (string-join($first, " "), string-join($second, " "))
};

declare
    %test:assertEquals("1 1 1", "2 2 2")
function fir:second-call-before-update() {
    let $_ := fir:store(1)
    let $f := fir:count#2
    let $first := $f($f, 2)
    let $_ := update insert <p/> into doc($fir:DOC)/doc
    let $second := $f($f, 2)
    let $_ := update insert (<p/>, <p/>, <p/>) into doc($fir:DOC)/doc
    return (string-join($first, " "), string-join($second, " "))
};
