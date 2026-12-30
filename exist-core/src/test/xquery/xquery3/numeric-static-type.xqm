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
 : The static type of a numeric expression covers all of its results. An argument is therefore checked against the
 : declared parameter type, and an operand is promoted by its value. fn:abs is declared to return xs:numeric.
 :)
module namespace nst="http://exist-db.org/xquery/test/numeric-static-type";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare %private function nst:integer($value as xs:integer) as item() {
    $value
};

declare
    %test:args("true") %test:assertError("XPTY0004")
    %test:args("false") %test:assertEquals(1)
function nst:argument-from-then-branch($condition as xs:boolean) {
    nst:integer(if ($condition) then abs(-1.5) else 1)
};

declare
    %test:args("true") %test:assertEquals(1)
    %test:args("false") %test:assertError("XPTY0004")
function nst:argument-from-else-branch($condition as xs:boolean) {
    nst:integer(if ($condition) then 1 else abs(-1.5))
};

declare
    %test:args("true") %test:assertEquals(2)
function nst:argument-is-an-integer($condition as xs:boolean) {
    nst:integer(if ($condition) then abs(-2) else 1)
};

declare %test:assertError("XPTY0004")
function nst:argument-integer-plus-decimal() {
    nst:integer(1 + 1.5)
};

declare %test:assertError("XPTY0004")
function nst:argument-decimal-minus-integer() {
    nst:integer(2.5 - 1)
};

declare %test:assertEquals(3)
function nst:argument-integer-plus-integer() {
    nst:integer(1 + 2)
};

declare
    %test:args("INF") %test:assertEquals("INF", "true")
    %test:args("2") %test:assertEquals("3.5", "true")
function nst:numeric-plus-decimal($number as xs:double) {
    let $result := abs($number) + 1.5
    return (string($result), string($result instance of xs:double))
};

declare
    %test:args("INF") %test:assertEquals("-INF", "true")
    %test:args("2") %test:assertEquals("-0.5", "true")
function nst:decimal-minus-numeric($number as xs:double) {
    let $result := 1.5 - abs($number)
    return (string($result), string($result instance of xs:double))
};

declare
    %test:args("INF", "true") %test:assertEquals("INF", "true")
    %test:args("2", "true") %test:assertEquals("3.5", "true")
    %test:args("2", "false") %test:assertEquals("2.5", "true")
function nst:conditional-plus-decimal($number as xs:double, $condition as xs:boolean) {
    let $result := (if ($condition) then abs($number) else 1e0) + 1.5
    return (string($result), string($result instance of xs:double))
};
