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

(:~ xs:numeric is a union type: a sequence may mix its member types (https://github.com/eXist-db/exist/issues/7251). :)
module namespace nvt="http://exist-db.org/xquery/test/numeric-variable-type";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $nvt:mixed as xs:numeric+ := (1, 1.5e0);

declare %test:assertEquals(2.5)
function nvt:module-variable() {
    sum($nvt:mixed)
};

declare %test:assertEquals(2.5)
function nvt:main-module-variable() {
    util:eval("declare variable $n as xs:numeric* := (1, 1.5e0); sum($n)")
};

declare %test:assertEquals(2.5)
function nvt:let() {
    let $n as xs:numeric* := (1, 1.5e0)
    return sum($n)
};

declare %test:assertEquals(2.5)
function nvt:typeswitch-case() {
    typeswitch ((1, 1.5e0))
        case $n as xs:numeric+ return sum($n)
        default return ()
};

declare %test:assertEquals("true", "true", "true", "true")
function nvt:let-keeps-item-types() {
    let $n as xs:numeric* := (1, 1.5, 1.5e0, xs:float(1.5))
    return (
        $n[1] instance of xs:integer,
        $n[2] instance of xs:decimal and not($n[2] instance of xs:integer),
        $n[3] instance of xs:double,
        $n[4] instance of xs:float
    )
};

declare %test:assertError("err:XPTY0004")
function nvt:main-module-variable-rejects-string() {
    util:eval("declare variable $n as xs:numeric* := (1, 'a'); count($n)")
};

declare %test:assertError("err:XPTY0004")
function nvt:let-rejects-string() {
    let $n as xs:numeric* := (1, "a")
    return count($n)
};
